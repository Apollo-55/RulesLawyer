package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchHit;
import io.github.apollo55.ruleslawyer.rulebook.service.FtsLanguage;
import io.github.apollo55.ruleslawyer.rulebook.service.SearchMode;
import io.github.apollo55.ruleslawyer.rulebook.service.SearchProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;

/**
 * JDBC repository for storing pgvector chunk embeddings and executing keyword, semantic, and
 * hybrid searches against {@code rule_chunks}.
 *
 * <p>Keyword retrieval always queries PostgreSQL {@code simple} full-text search together with
 * each rulebook's configured {@link FtsLanguage} dictionary (falling back to {@code ILIKE} when
 * FTS matches nothing). Semantic retrieval ranks chunks by pgvector cosine distance ({@code <=>}),
 * and {@link SearchMode#HYBRID} fuses both rankings using weighted Reciprocal Rank Fusion (RRF)
 * plus small heading-match boosts.
 */
@Repository
public class RuleChunkSearchRepository {

    private static final String UPDATE_EMBEDDING_SQL = """
            UPDATE rule_chunks
            SET embedding = CAST(:embedding AS vector)
            WHERE id = :chunkId
            """;

    private static final String CLEAR_EMBEDDINGS_SQL = """
            UPDATE rule_chunks
            SET embedding = NULL
            WHERE rulebook_id = :rulebookId
            """;

    private static final String UPDATE_FTS_LANGUAGE_SQL = """
            UPDATE rule_chunks
            SET fts_language = :ftsLanguage
            WHERE rulebook_id = :rulebookId
            """;

    // Search CTE pipeline:
    // 1. fts_matches: scores chunks via 'simple' + per-rulebook FtsLanguage websearch_to_tsquery
    //    (interpolated strictly from the closed FtsLanguage enum) and adds a heading boost.
    // 2. ilike_matches: fallback triggered only when fts_matches is empty (e.g., symbols or exact substrings).
    // 3. keyword_ranked / vector_ranked: independently rank each candidate set up to :candidateLimit.
    // 4. combined: emits raw fts_score (KEYWORD), (1 - cosine_distance) (SEMANTIC), or weighted RRF
    //    (weight / (rrfK + rank)) plus small section title (+0.005) / path (+0.0025) boosts (HYBRID).
    private static final String SEARCH_SQL_TEMPLATE = """
            WITH fts_matches AS (
                SELECT
                    c.id AS chunk_id,
                    c.rulebook_id,
                    c.chunk_index,
                    (
                        %s
                        + CASE
                            WHEN c.section_title IS NOT NULL
                                 AND c.section_title ILIKE CAST(:ilikePattern AS text) ESCAPE '\\' THEN 0.5
                            WHEN c.section_path IS NOT NULL
                                 AND c.section_path ILIKE CAST(:ilikePattern AS text) ESCAPE '\\' THEN 0.25
                            ELSE 0.0
                          END
                    ) AS fts_score
                FROM rule_chunks c
                WHERE CAST(:mode AS text) IN ('HYBRID', 'KEYWORD')
                  AND (CAST(:rulebookId AS bigint) IS NULL OR c.rulebook_id = CAST(:rulebookId AS bigint))
                  AND (
                      %s
                  )
                ORDER BY fts_score DESC, c.rulebook_id ASC, c.chunk_index ASC
                LIMIT :candidateLimit
            ),
            """;

    private static final String SEARCH_SQL_SUFFIX = """
            ilike_matches AS (
                SELECT
                    c.id AS chunk_id,
                    c.rulebook_id,
                    c.chunk_index,
                    CASE
                        WHEN c.section_title IS NOT NULL
                             AND c.section_title ILIKE CAST(:ilikePattern AS text) ESCAPE '\\' THEN 0.3
                        WHEN c.section_path IS NOT NULL
                             AND c.section_path ILIKE CAST(:ilikePattern AS text) ESCAPE '\\' THEN 0.2
                        ELSE 0.1
                    END AS fts_score
                FROM rule_chunks c
                WHERE CAST(:mode AS text) IN ('HYBRID', 'KEYWORD')
                  AND NOT EXISTS (SELECT 1 FROM fts_matches)
                  AND (CAST(:rulebookId AS bigint) IS NULL OR c.rulebook_id = CAST(:rulebookId AS bigint))
                  AND (
                      c.content ILIKE CAST(:ilikePattern AS text) ESCAPE '\\'
                      OR (c.section_title IS NOT NULL AND c.section_title ILIKE CAST(:ilikePattern AS text) ESCAPE '\\')
                      OR (c.section_path IS NOT NULL AND c.section_path ILIKE CAST(:ilikePattern AS text) ESCAPE '\\')
                  )
                ORDER BY fts_score DESC, c.rulebook_id ASC, c.chunk_index ASC
                LIMIT :candidateLimit
            ),
            keyword_ranked AS (
                SELECT
                    chunk_id,
                    CAST(fts_score AS double precision) AS fts_score,
                    ROW_NUMBER() OVER (ORDER BY fts_score DESC, rulebook_id ASC, chunk_index ASC) AS kw_rank
                FROM (
                    SELECT chunk_id, rulebook_id, chunk_index, fts_score FROM fts_matches
                    UNION ALL
                    SELECT chunk_id, rulebook_id, chunk_index, fts_score FROM ilike_matches
                ) kw
            ),
            vector_matches AS (
                SELECT
                    c.id AS chunk_id,
                    (c.embedding <=> CAST(:queryVector AS vector)) AS distance
                FROM rule_chunks c
                WHERE CAST(:mode AS text) IN ('HYBRID', 'SEMANTIC')
                  AND CAST(:queryVector AS vector) IS NOT NULL
                  AND c.embedding IS NOT NULL
                  AND (CAST(:rulebookId AS bigint) IS NULL OR c.rulebook_id = CAST(:rulebookId AS bigint))
                ORDER BY c.embedding <=> CAST(:queryVector AS vector) ASC
                LIMIT :candidateLimit
            ),
            vector_ranked AS (
                SELECT
                    chunk_id,
                    CAST((1.0 - distance) AS double precision) AS vec_score,
                    ROW_NUMBER() OVER (ORDER BY distance ASC, chunk_id ASC) AS vec_rank
                FROM vector_matches
            ),
            combined AS (
                SELECT
                    COALESCE(k.chunk_id, v.chunk_id) AS chunk_id,
                    CAST(
                        CASE
                            WHEN CAST(:mode AS text) = 'KEYWORD' THEN COALESCE(k.fts_score, 0.0)
                            WHEN CAST(:mode AS text) = 'SEMANTIC' THEN COALESCE(v.vec_score, 0.0)
                            ELSE (
                                CASE
                                    WHEN k.kw_rank IS NOT NULL
                                    THEN (CAST(:ftsWeight AS double precision) / (CAST(:rrfK AS double precision) + k.kw_rank))
                                    ELSE 0.0
                                END
                                + CASE
                                    WHEN v.vec_rank IS NOT NULL
                                    THEN (CAST(:vectorWeight AS double precision) / (CAST(:rrfK AS double precision) + v.vec_rank))
                                    ELSE 0.0
                                  END
                                + CASE
                                    WHEN c.section_title IS NOT NULL
                                         AND c.section_title ILIKE CAST(:ilikePattern AS text) ESCAPE '\\' THEN 0.005
                                    WHEN c.section_path IS NOT NULL
                                         AND c.section_path ILIKE CAST(:ilikePattern AS text) ESCAPE '\\' THEN 0.0025
                                    ELSE 0.0
                                  END
                            )
                        END
                        AS double precision
                    ) AS score
                FROM keyword_ranked k
                FULL OUTER JOIN vector_ranked v ON k.chunk_id = v.chunk_id
                JOIN rule_chunks c ON c.id = COALESCE(k.chunk_id, v.chunk_id)
            )
            SELECT
                r.id AS rulebook_id,
                r.title AS rulebook_title,
                r.game_system AS game_system,
                c.id AS chunk_id,
                c.chunk_index AS chunk_index,
                s.id AS section_id,
                c.section_title AS section_title,
                c.section_path AS section_path,
                c.page_number AS page_number,
                c.content AS content,
                comb.score AS score
            FROM combined comb
            JOIN rule_chunks c ON c.id = comb.chunk_id
            JOIN rulebooks r ON r.id = c.rulebook_id
            LEFT JOIN rulebook_sections s ON s.id = c.section_id
            ORDER BY comb.score DESC, r.id ASC, c.chunk_index ASC
            LIMIT :limit OFFSET :offset
            """;

    private final JdbcClient jdbcClient;
    private final SearchProperties searchProperties;

    /**
     * Pair of a chunk primary key and its embedding vector for persistence.
     *
     * @param chunkId identifier of the {@code rule_chunks} row to update
     * @param vector  non-empty embedding vector containing only finite values
     */
    public record ChunkVector(Long chunkId, float[] vector) {
    }

    /**
     * Paginated search response containing the current slice of hits and whether further pages exist.
     *
     * @param hits    ordered search hits for the requested page
     * @param hasMore {@code true} if at least one additional hit exists beyond this page
     */
    public record SearchPage(List<RuleSearchHit> hits, boolean hasMore) {
    }

    /**
     * Creates a search repository backed by the given JDBC client and search tuning properties.
     *
     * @param jdbcClient       Spring JDBC client used for native SQL queries and updates
     * @param searchProperties configuration properties supplying RRF weights, {@code rrfK}, and candidate limits
     */
    public RuleChunkSearchRepository(JdbcClient jdbcClient, SearchProperties searchProperties) {
        this.jdbcClient = jdbcClient;
        this.searchProperties = searchProperties;
    }

    /**
     * Persists embedding vectors onto their corresponding {@code rule_chunks} rows.
     *
     * @param vectors chunk ID and vector pairs to write; no-op if {@code null} or empty
     * @throws IllegalArgumentException if any entry or its {@code chunkId} is {@code null},
     *                                  or if any vector is {@code null}, empty, or contains non-finite values
     */
    public void updateEmbeddings(List<ChunkVector> vectors) {
        if (vectors == null || vectors.isEmpty()) {
            return;
        }
        for (ChunkVector chunkVector : vectors) {
            if (chunkVector == null || chunkVector.chunkId() == null) {
                throw new IllegalArgumentException("ChunkVector and chunkId must not be null");
            }
            String literal = toVectorLiteral(chunkVector.vector());
            jdbcClient.sql(UPDATE_EMBEDDING_SQL)
                    .param("embedding", literal, Types.VARCHAR)
                    .param("chunkId", chunkVector.chunkId(), Types.BIGINT)
                    .update();
        }
    }

    /**
     * Clears stored embedding vectors ({@code SET embedding = NULL}) for every chunk in a rulebook.
     *
     * @param rulebookId identifier of the rulebook whose chunk embeddings should be cleared
     * @throws IllegalArgumentException if {@code rulebookId} is {@code null}
     */
    public void clearEmbeddings(Long rulebookId) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        jdbcClient.sql(CLEAR_EMBEDDINGS_SQL)
                .param("rulebookId", rulebookId, Types.BIGINT)
                .update();
    }

    /**
     * Updates {@code fts_language} on every chunk of a rulebook, triggering PostgreSQL to rebuild
     * each chunk's {@code search_vector} and update the GIN index.
     *
     * @param rulebookId identifier of the rulebook whose chunks should be re-indexed
     * @param language   target {@link FtsLanguage} configuration
     * @throws IllegalArgumentException if {@code rulebookId} or {@code language} is {@code null}
     */
    public void updateFtsLanguage(Long rulebookId, FtsLanguage language) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        if (language == null) {
            throw new IllegalArgumentException("language must not be null");
        }
        jdbcClient.sql(UPDATE_FTS_LANGUAGE_SQL)
                .param("ftsLanguage", language.postgresConfig(), Types.VARCHAR)
                .param("rulebookId", rulebookId, Types.BIGINT)
                .update();
    }

    /**
     * Searches rulebook chunks using {@link FtsLanguage#ENGLISH} together with {@code simple} for FTS ranking.
     *
     * @see #search(Long, String, float[], SearchMode, int, int, Collection)
     */
    public SearchPage search(
            Long rulebookId,
            String query,
            float[] queryEmbedding,
            SearchMode mode,
            int page,
            int size
    ) {
        return search(rulebookId, query, queryEmbedding, mode, page, size, List.of(FtsLanguage.ENGLISH));
    }

    /**
     * Searches rulebook chunks using keyword, semantic, or hybrid scoring and returns one page of results.
     *
     * <p>When {@code mode} is {@code null}, {@link SearchMode#HYBRID} is used. If hybrid search is
     * requested with a {@code null} {@code queryEmbedding} (for example when embeddings are disabled),
     * the search degrades to {@link SearchMode#KEYWORD}.
     *
     * @param rulebookId     optional rulebook filter; {@code null} searches across all rulebooks
     * @param query          user search query; must not be {@code null} or blank
     * @param queryEmbedding embedded query vector; required when {@code mode} is {@link SearchMode#SEMANTIC}
     * @param mode           search strategy to apply, or {@code null} to default to {@link SearchMode#HYBRID}
     * @param page           0-based page index (clamped to {@code >= 0})
     * @param size           maximum number of hits per page (clamped to {@code >= 1})
     * @param ftsLanguages   active FTS dictionaries to match alongside {@code simple} (only matching each chunk's {@code fts_language})
     * @return a {@link SearchPage} with up to {@code size} ranked hits and a {@code hasMore} flag
     * @throws IllegalArgumentException if {@code query} is {@code null} or blank, if {@code mode} is
     *                                  {@link SearchMode#SEMANTIC} with a {@code null} {@code queryEmbedding},
     *                                  or if {@code queryEmbedding} is empty or contains non-finite values
     */
    public SearchPage search(
            Long rulebookId,
            String query,
            float[] queryEmbedding,
            SearchMode mode,
            int page,
            int size,
            Collection<FtsLanguage> ftsLanguages
    ) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }

        SearchMode effectiveMode = (mode == null) ? SearchMode.HYBRID : mode;
        if (effectiveMode == SearchMode.SEMANTIC && queryEmbedding == null) {
            throw new IllegalArgumentException("queryEmbedding must not be null when mode is SEMANTIC");
        }
        // Degrade HYBRID to KEYWORD when no query vector is available; SEMANTIC fails fast above.
        if (effectiveMode == SearchMode.HYBRID && queryEmbedding == null) {
            effectiveMode = SearchMode.KEYWORD;
        }

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, size);
        // Fetch one extra row (size + 1) to detect whether a next page exists without a COUNT(*) query.
        int limit = safeSize + 1;
        int offset = safePage * safeSize;
        // Expand candidateLimit when paging deep so the CTEs retain enough rows to reach offset + limit.
        int candidateLimit = Math.max(searchProperties.getCandidateLimit(), offset + limit);

        String trimmedQuery = query.strip();
        String ilikePattern = "%" + escapeLike(trimmedQuery) + "%";
        // Skip vector serialization when running in KEYWORD mode so :queryVector remains NULL.
        String queryVectorLiteral = (effectiveMode == SearchMode.KEYWORD || queryEmbedding == null)
                ? null
                : toVectorLiteral(queryEmbedding);

        String searchSql = buildSearchSql(ftsLanguages);
        List<RuleSearchHit> rows = jdbcClient.sql(searchSql)
                .param("rulebookId", rulebookId, Types.BIGINT)
                .param("query", trimmedQuery, Types.VARCHAR)
                .param("ilikePattern", ilikePattern, Types.VARCHAR)
                .param("queryVector", queryVectorLiteral, Types.VARCHAR)
                .param("mode", effectiveMode.name(), Types.VARCHAR)
                .param("candidateLimit", candidateLimit, Types.INTEGER)
                .param("rrfK", searchProperties.getRrfK(), Types.INTEGER)
                .param("ftsWeight", searchProperties.getFtsWeight(), Types.DOUBLE)
                .param("vectorWeight", searchProperties.getVectorWeight(), Types.DOUBLE)
                .param("limit", limit, Types.INTEGER)
                .param("offset", offset, Types.INTEGER)
                .query((rs, rowNum) -> {
                    Number scoreNum = (Number) rs.getObject("score");
                    Double score = scoreNum != null ? scoreNum.doubleValue() : null;
                    return new RuleSearchHit(
                            rs.getLong("rulebook_id"),
                            rs.getString("rulebook_title"),
                            rs.getString("game_system"),
                            rs.getLong("chunk_id"),
                            rs.getInt("chunk_index"),
                            rs.getObject("section_id", Long.class),
                            rs.getString("section_title"),
                            rs.getString("section_path"),
                            rs.getObject("page_number", Integer.class),
                            rs.getString("content"),
                            score
                    );
                })
                .list();

        boolean hasMore = rows.size() > safeSize;
        List<RuleSearchHit> hits = hasMore ? rows.subList(0, safeSize) : rows;
        return new SearchPage(hits, hasMore);
    }

    private String toVectorLiteral(float[] vector) {
        if (vector == null || vector.length == 0) {
            throw new IllegalArgumentException("Embedding vector must not be null or empty");
        }
        // Format as pgvector's '[v0,v1,...]' literal and reject NaN/Infinity which PostgreSQL rejects.
        StringBuilder sb = new StringBuilder(vector.length * 8 + 2);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            float v = vector[i];
            if (!Float.isFinite(v)) {
                throw new IllegalArgumentException("Embedding vector contains non-finite value at index " + i);
            }
            if (i > 0) {
                sb.append(',');
            }
            sb.append(v);
        }
        sb.append(']');
        return sb.toString();
    }

    private String buildSearchSql(Collection<FtsLanguage> ftsLanguages) {
        EnumSet<FtsLanguage> activeLanguages = EnumSet.noneOf(FtsLanguage.class);
        if (ftsLanguages != null) {
            for (FtsLanguage language : ftsLanguages) {
                if (language != null && language != FtsLanguage.SIMPLE) {
                    activeLanguages.add(language);
                }
            }
        }

        StringBuilder scoreExpr = new StringBuilder(
                "ts_rank_cd(c.search_vector, websearch_to_tsquery('simple', CAST(:query AS text)))"
        );
        StringBuilder whereExpr = new StringBuilder(
                "c.search_vector @@ websearch_to_tsquery('simple', CAST(:query AS text))"
        );

        for (FtsLanguage language : activeLanguages) {
            String cfg = language.postgresConfig();
            scoreExpr.append("\n                        + CASE WHEN c.fts_language = '")
                    .append(cfg)
                    .append("' THEN ts_rank_cd(c.search_vector, websearch_to_tsquery('")
                    .append(cfg)
                    .append("', CAST(:query AS text))) ELSE 0.0 END");
            whereExpr.append("\n                      OR (c.fts_language = '")
                    .append(cfg)
                    .append("' AND c.search_vector @@ websearch_to_tsquery('")
                    .append(cfg)
                    .append("', CAST(:query AS text)))");
        }

        return SEARCH_SQL_TEMPLATE.formatted(scoreExpr, whereExpr) + "\n" + SEARCH_SQL_SUFFIX;
    }

    private String escapeLike(String value) {
        // Escape backslash and LIKE wildcards to match the query's literal text under ESCAPE '\'.
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
