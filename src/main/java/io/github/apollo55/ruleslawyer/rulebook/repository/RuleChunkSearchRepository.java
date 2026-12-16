package io.github.apollo55.ruleslawyer.rulebook.repository;

import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchHit;
import io.github.apollo55.ruleslawyer.rulebook.service.SearchMode;
import io.github.apollo55.ruleslawyer.rulebook.service.SearchProperties;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.util.List;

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

    private static final String SEARCH_SQL = """
            WITH fts_matches AS (
                SELECT
                    c.id AS chunk_id,
                    c.rulebook_id,
                    c.chunk_index,
                    (
                        ts_rank_cd(c.search_vector, websearch_to_tsquery('simple', CAST(:query AS text)))
                        + ts_rank_cd(c.search_vector, websearch_to_tsquery('english', CAST(:query AS text)))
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
                      c.search_vector @@ websearch_to_tsquery('simple', CAST(:query AS text))
                      OR c.search_vector @@ websearch_to_tsquery('english', CAST(:query AS text))
                  )
                ORDER BY fts_score DESC, c.rulebook_id ASC, c.chunk_index ASC
                LIMIT :candidateLimit
            ),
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

    public record ChunkVector(Long chunkId, float[] vector) {
    }

    public record SearchPage(List<RuleSearchHit> hits, boolean hasMore) {
    }

    public RuleChunkSearchRepository(JdbcClient jdbcClient, SearchProperties searchProperties) {
        this.jdbcClient = jdbcClient;
        this.searchProperties = searchProperties;
    }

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

    public void clearEmbeddings(Long rulebookId) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        jdbcClient.sql(CLEAR_EMBEDDINGS_SQL)
                .param("rulebookId", rulebookId, Types.BIGINT)
                .update();
    }

    public SearchPage search(
            Long rulebookId,
            String query,
            float[] queryEmbedding,
            SearchMode mode,
            int page,
            int size
    ) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }

        SearchMode effectiveMode = (mode == null) ? SearchMode.HYBRID : mode;
        if (effectiveMode == SearchMode.SEMANTIC && queryEmbedding == null) {
            throw new IllegalArgumentException("queryEmbedding must not be null when mode is SEMANTIC");
        }
        if (effectiveMode == SearchMode.HYBRID && queryEmbedding == null) {
            effectiveMode = SearchMode.KEYWORD;
        }

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, size);
        int limit = safeSize + 1;
        int offset = safePage * safeSize;
        int candidateLimit = Math.max(searchProperties.getCandidateLimit(), offset + limit);

        String trimmedQuery = query.strip();
        String ilikePattern = "%" + escapeLike(trimmedQuery) + "%";
        String queryVectorLiteral = (effectiveMode == SearchMode.KEYWORD || queryEmbedding == null)
                ? null
                : toVectorLiteral(queryEmbedding);

        List<RuleSearchHit> rows = jdbcClient.sql(SEARCH_SQL)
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

    private String escapeLike(String value) {
        return value
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
