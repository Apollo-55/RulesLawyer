package io.github.apollo55.ruleslawyer.rulebook.service;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;
import io.github.apollo55.ruleslawyer.rulebook.domain.Rulebook;
import io.github.apollo55.ruleslawyer.rulebook.domain.RulebookSection;
import io.github.apollo55.ruleslawyer.rulebook.dto.ImportJobStatus;
import io.github.apollo55.ruleslawyer.rulebook.dto.ReembedResult;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkContextItem;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSectionResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookMarkdownResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookTocResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.TocEntryResponse;
import io.github.apollo55.ruleslawyer.rulebook.repository.RuleChunkRepository;
import io.github.apollo55.ruleslawyer.rulebook.repository.RuleChunkSearchRepository;
import io.github.apollo55.ruleslawyer.rulebook.repository.RulebookRepository;
import io.github.apollo55.ruleslawyer.rulebook.repository.RulebookSectionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Application service coordinating rulebook ingestion, Markdown storage, hierarchical section
 * and chunk retrieval, hybrid/keyword/semantic search, embedding management, and deletion.
 */
@Service
public class RulebookService {

    private static final Logger log = LoggerFactory.getLogger(RulebookService.class);

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 25;
    private static final int MAX_CHUNK_CONTEXT = 3;
    private static final int DEFAULT_TOC_LIMIT = 100;
    private static final int MAX_TOC_LIMIT = 500;
    private static final int DEFAULT_SECTION_MAX_CHARS = 12_000;
    private static final int MAX_SECTION_MAX_CHARS = 50_000;

    private final RulebookRepository rulebookRepository;
    private final RuleChunkRepository ruleChunkRepository;
    private final RulebookSectionRepository rulebookSectionRepository;
    private final RuleChunkSearchRepository ruleChunkSearchRepository;
    private final RulebookExtractor rulebookExtractor;
    private final MarkdownDocumentParser markdownDocumentParser;
    private final MarkdownStorageService markdownStorageService;
    private final ChunkEmbeddingService chunkEmbeddingService;
    private final SearchProperties searchProperties;
    private final TransactionTemplate transactionTemplate;

    /**
     * Constructs a {@code RulebookService} with its required repositories and processing services.
     *
     * @param rulebookRepository        repository for rulebook aggregate persistence
     * @param ruleChunkRepository       repository for chunk lookups and ordered fetches
     * @param rulebookSectionRepository repository for section and table-of-contents queries
     * @param ruleChunkSearchRepository native search and vector-update repository
     * @param rulebookExtractor         extractor converting PDF payloads into Markdown
     * @param markdownDocumentParser    parser splitting Markdown into sections and chunks
     * @param markdownStorageService    filesystem storage service for raw Markdown snapshots
     * @param chunkEmbeddingService     embedding generator for chunk indexing and query vectors
     * @param searchProperties          search configuration including the default FTS language
     * @param transactionTemplate       programmatic transaction template for short commit phases
     */
    public RulebookService(
            RulebookRepository rulebookRepository,
            RuleChunkRepository ruleChunkRepository,
            RulebookSectionRepository rulebookSectionRepository,
            RuleChunkSearchRepository ruleChunkSearchRepository,
            RulebookExtractor rulebookExtractor,
            MarkdownDocumentParser markdownDocumentParser,
            MarkdownStorageService markdownStorageService,
            ChunkEmbeddingService chunkEmbeddingService,
            SearchProperties searchProperties,
            TransactionTemplate transactionTemplate
    ) {
        this.rulebookRepository = rulebookRepository;
        this.ruleChunkRepository = ruleChunkRepository;
        this.rulebookSectionRepository = rulebookSectionRepository;
        this.ruleChunkSearchRepository = ruleChunkSearchRepository;
        this.rulebookExtractor = rulebookExtractor;
        this.markdownDocumentParser = markdownDocumentParser;
        this.markdownStorageService = markdownStorageService;
        this.chunkEmbeddingService = chunkEmbeddingService;
        this.searchProperties = searchProperties;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Extracts Markdown from a PDF upload using the configured default FTS language.
     *
     * @see #importRulebook(String, String, byte[], String)
     */
    public RulebookSummary importRulebook(String title, String gameSystem, byte[] pdfBytes) {
        return importRulebook(title, gameSystem, pdfBytes, null, null);
    }

    /**
     * Extracts Markdown from a PDF upload, parses sections and chunks, persists the rulebook,
     * writes the Markdown file to disk, and generates chunk embeddings if an embedding model is active.
     *
     * <p>Extraction, parsing, and embedding API calls run outside database transactions. Once the
     * rulebook, sections, chunks, and Markdown file are durably committed in Phase 1, a Phase 2
     * embedding failure preserves the stored rulebook and reports how to retry via re-embedding.
     *
     * @param title      display title of the rulebook; must not be blank
     * @param gameSystem tabletop system name (e.g. {@code "D&D 5e"}); must not be blank
     * @param pdfBytes   raw PDF document bytes; must not be {@code null} or empty
     * @param language   optional PostgreSQL FTS language, ISO code, or BCP-47 tag (defaults to configured default)
     * @return summary of the newly ingested rulebook
     * @throws IllegalArgumentException if any required argument is blank/empty or {@code language} is unsupported
     * @throws InvalidPdfException      if PDF validation or Markdown extraction fails
     */
    public RulebookSummary importRulebook(String title, String gameSystem, byte[] pdfBytes, String language) {
        return importRulebook(title, gameSystem, pdfBytes, language, null);
    }

    /**
     * Extracts Markdown from a PDF upload, parses sections and chunks, persists the rulebook,
     * writes the Markdown file to disk, and generates chunk embeddings if an embedding model is active,
     * emitting lifecycle stage transitions to {@code progressCallback} when provided.
     *
     * <p>Extraction, parsing, and embedding API calls run outside database transactions. Once the
     * rulebook, sections, chunks, and Markdown file are durably committed in Phase 1, a Phase 2
     * embedding failure preserves the stored rulebook and reports how to retry via re-embedding.
     *
     * @param title            display title of the rulebook; must not be blank
     * @param gameSystem       tabletop system name (e.g. {@code "D&D 5e"}); must not be blank
     * @param pdfBytes         raw PDF document bytes; must not be {@code null} or empty
     * @param language         optional PostgreSQL FTS language, ISO code, or BCP-47 tag (defaults to configured default)
     * @param progressCallback optional callback receiving stage updates ({@link ImportJobStatus#EXTRACTING},
     *                         {@link ImportJobStatus#PARSING}, {@link ImportJobStatus#EMBEDDING})
     * @return summary of the newly ingested rulebook
     * @throws IllegalArgumentException if any required argument is blank/empty or {@code language} is unsupported
     * @throws InvalidPdfException      if PDF validation or Markdown extraction fails
     */
    public RulebookSummary importRulebook(
            String title,
            String gameSystem,
            byte[] pdfBytes,
            String language,
            Consumer<ImportJobStatus> progressCallback
    ) {
        return importRulebook(
                title,
                gameSystem,
                pdfBytes,
                language,
                RulebookExtractor.ExtractionOptions.defaults(),
                progressCallback
        );
    }

    /**
     * Extracts Markdown from a PDF upload using optional per-request extraction overrides,
     * parses sections and chunks, persists the rulebook, writes the Markdown file to disk,
     * and generates chunk embeddings if an embedding model is active, emitting lifecycle stage
     * transitions to {@code progressCallback} when provided.
     *
     * <p>Extraction, parsing, and embedding API calls run outside database transactions. Once the
     * rulebook, sections, chunks, and Markdown file are durably committed in Phase 1, a Phase 2
     * embedding failure preserves the stored rulebook and reports how to retry via re-embedding.
     *
     * @param title            display title of the rulebook; must not be blank
     * @param gameSystem       tabletop system name (e.g. {@code "D&D 5e"}); must not be blank
     * @param pdfBytes         raw PDF document bytes; must not be {@code null} or empty
     * @param language         optional PostgreSQL FTS language, ISO code, or BCP-47 tag (defaults to configured default)
     * @param options          optional per-request PDF extraction overrides; {@code null} uses configured defaults
     * @param progressCallback optional callback receiving stage updates ({@link ImportJobStatus#EXTRACTING},
     *                         {@link ImportJobStatus#PARSING}, {@link ImportJobStatus#EMBEDDING})
     * @return summary of the newly ingested rulebook
     * @throws IllegalArgumentException if any required argument is blank/empty, {@code language} is unsupported,
     *                                  or any extraction option is invalid
     * @throws InvalidPdfException      if PDF validation or Markdown extraction fails
     */
    public RulebookSummary importRulebook(
            String title,
            String gameSystem,
            byte[] pdfBytes,
            String language,
            RulebookExtractor.ExtractionOptions options,
            Consumer<ImportJobStatus> progressCallback
    ) {
        String normalizedTitle = requireNonBlank(title, "title");
        String normalizedSystem = requireNonBlank(gameSystem, "gameSystem");
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new IllegalArgumentException("pdfBytes must not be empty");
        }
        FtsLanguage resolvedLanguage = FtsLanguage.resolveOrDefault(
                language, searchProperties.resolveDefaultFtsLanguage()
        );
        RulebookExtractor.ExtractionOptions effectiveOptions =
                options != null ? options : RulebookExtractor.ExtractionOptions.defaults();

        notifyProgress(progressCallback, ImportJobStatus.EXTRACTING);
        RulebookExtractor.ExtractedDocument extracted = rulebookExtractor.extract(pdfBytes, effectiveOptions);
        notifyProgress(progressCallback, ImportJobStatus.PARSING);
        MarkdownDocumentParser.ParsedDocument parsed =
                markdownDocumentParser.parse(extracted.markdown(), normalizedTitle);
        return persistMarkdownRulebook(
                normalizedTitle,
                normalizedSystem,
                resolvedLanguage,
                extracted.totalPages(),
                extracted.markdown(),
                parsed,
                progressCallback
        );
    }

    /**
     * Parses and imports pre-extracted Markdown text using the configured default FTS language.
     *
     * @see #importMarkdownRulebook(String, String, String, String)
     */
    public RulebookSummary importMarkdownRulebook(String title, String gameSystem, String markdown) {
        return importMarkdownRulebook(title, gameSystem, markdown, null, null);
    }

    /**
     * Parses and imports pre-extracted Markdown text as a rulebook, deriving the page count from
     * embedded page markers when present.
     *
     * <p>Parsing and embedding API calls run outside database transactions. Once the rulebook,
     * sections, chunks, and Markdown file are durably committed in Phase 1, a Phase 2 embedding
     * failure preserves the stored rulebook and reports how to retry via re-embedding.
     *
     * @param title      display title of the rulebook; must not be blank
     * @param gameSystem tabletop system name; must not be blank
     * @param markdown   Markdown text to parse and store; must not be blank or contain NUL bytes
     * @param language   optional PostgreSQL FTS language, ISO code, or BCP-47 tag (defaults to configured default)
     * @return summary of the newly ingested rulebook
     * @throws IllegalArgumentException if any required argument is blank, {@code markdown} contains binary NUL bytes,
     *                                  or {@code language} is unsupported
     */
    public RulebookSummary importMarkdownRulebook(String title, String gameSystem, String markdown, String language) {
        return importMarkdownRulebook(title, gameSystem, markdown, language, null);
    }

    /**
     * Parses and imports pre-extracted Markdown text as a rulebook, deriving the page count from
     * embedded page markers when present and emitting lifecycle stage transitions to
     * {@code progressCallback} when provided.
     *
     * <p>Parsing and embedding API calls run outside database transactions. Once the rulebook,
     * sections, chunks, and Markdown file are durably committed in Phase 1, a Phase 2 embedding
     * failure preserves the stored rulebook and reports how to retry via re-embedding.
     *
     * @param title            display title of the rulebook; must not be blank
     * @param gameSystem       tabletop system name; must not be blank
     * @param markdown         Markdown text to parse and store; must not be blank or contain NUL bytes
     * @param language         optional PostgreSQL FTS language, ISO code, or BCP-47 tag (defaults to configured default)
     * @param progressCallback optional callback receiving stage updates ({@link ImportJobStatus#PARSING},
     *                         {@link ImportJobStatus#EMBEDDING})
     * @return summary of the newly ingested rulebook
     * @throws IllegalArgumentException if any required argument is blank, {@code markdown} contains binary NUL bytes,
     *                                  or {@code language} is unsupported
     */
    public RulebookSummary importMarkdownRulebook(
            String title,
            String gameSystem,
            String markdown,
            String language,
            Consumer<ImportJobStatus> progressCallback
    ) {
        String normalizedTitle = requireNonBlank(title, "title");
        String normalizedSystem = requireNonBlank(gameSystem, "gameSystem");
        if (markdown == null || markdown.isBlank()) {
            throw new IllegalArgumentException("markdown must not be blank");
        }
        // Reject raw binary payloads (e.g. a PDF mistakenly submitted to the Markdown endpoint).
        if (markdown.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("markdown must not contain binary data");
        }
        FtsLanguage resolvedLanguage = FtsLanguage.resolveOrDefault(
                language, searchProperties.resolveDefaultFtsLanguage()
        );

        notifyProgress(progressCallback, ImportJobStatus.PARSING);
        MarkdownDocumentParser.ParsedDocument parsed =
                markdownDocumentParser.parse(markdown, normalizedTitle);
        int pageCount = resolveMaxPage(parsed);
        return persistMarkdownRulebook(
                normalizedTitle,
                normalizedSystem,
                resolvedLanguage,
                pageCount,
                markdown,
                parsed,
                progressCallback
        );
    }

    /**
     * Persists a rulebook using two distinct phases so long-running embedding calls neither hold a
     * database connection open nor roll back already-extracted rulebook content on failure:
     * <ol>
     *   <li>Phase 1 (short transaction): saves the {@link Rulebook} ({@code embeddingModel=null}),
     *       sections, Markdown snapshot on disk (with compensating deletion only for Phase 1 errors),
     *       and chunks, then commits.</li>
     *   <li>Phase 2 (when embeddings are enabled): computes vectors outside any transaction, then
     *       persists vectors and {@code embeddingModel} in a second short transaction. On failure,
     *       Phase 1 data and the Markdown file remain intact and an actionable error is thrown.</li>
     * </ol>
     */
    private RulebookSummary persistMarkdownRulebook(
            String normalizedTitle,
            String normalizedSystem,
            FtsLanguage resolvedLanguage,
            int pageCount,
            String markdown,
            MarkdownDocumentParser.ParsedDocument parsed,
            Consumer<ImportJobStatus> progressCallback
    ) {
        String ftsLanguageConfig = resolvedLanguage.postgresConfig();
        PersistedRulebook persisted = Objects.requireNonNull(
                transactionTemplate.execute(status -> {
                    Rulebook rulebook = new Rulebook(normalizedTitle, normalizedSystem, pageCount, ftsLanguageConfig);

                    List<SectionMapping> mappings = new ArrayList<>(parsed.sections().size());
                    for (MarkdownDocumentParser.ParsedSection parsedSection : parsed.sections()) {
                        RulebookSection section = new RulebookSection(
                                parsedSection.sectionIndex(),
                                parsedSection.level(),
                                parsedSection.title(),
                                parsedSection.sectionPath(),
                                parsedSection.startPage(),
                                parsedSection.endPage()
                        );
                        rulebook.addSection(section);
                        mappings.add(new SectionMapping(section, parsedSection));
                    }

                    // Flush early to obtain generated Rulebook and RulebookSection IDs for the filename and chunk FKs.
                    Rulebook saved = rulebookRepository.saveAndFlush(rulebook);

                    String markdownFile = markdownStorageService.save(saved.getId(), saved.getTitle(), markdown);
                    try {
                        saved.setMarkdownFile(markdownFile);

                        for (SectionMapping mapping : mappings) {
                            RulebookSection persistedSection = mapping.entity();
                            MarkdownDocumentParser.ParsedSection parsedSection = mapping.parsed();
                            for (MarkdownDocumentParser.ParsedChunk parsedChunk : parsedSection.chunks()) {
                                saved.addChunk(new RuleChunk(
                                        parsedChunk.pageNumber(),
                                        parsedChunk.chunkIndex(),
                                        persistedSection,
                                        persistedSection.getTitle(),
                                        persistedSection.getSectionPath(),
                                        parsedChunk.content(),
                                        ftsLanguageConfig
                                ));
                            }
                        }

                        // Flush chunks before committing so each RuleChunk has its database ID for Phase 2 vector updates.
                        saved = rulebookRepository.saveAndFlush(saved);
                        List<ChunkEmbeddingService.ChunkEmbeddingInput> embeddingInputs =
                                toEmbeddingInputs(saved.getChunks());
                        return new PersistedRulebook(saved.getId(), RulebookSummary.from(saved), embeddingInputs);
                    } catch (RuntimeException e) {
                        // Compensate for the filesystem write since DB rollback will not remove the saved file.
                        markdownStorageService.deleteIfExists(markdownFile);
                        throw e;
                    }
                }),
                "Rulebook persistence transaction returned null"
        );

        if (!chunkEmbeddingService.isEnabled()) {
            return persisted.summary();
        }

        notifyProgress(progressCallback, ImportJobStatus.EMBEDDING);
        Long rulebookId = persisted.rulebookId();
        try {
            // Compute vectors outside any open DB transaction so API calls and retries hold no connection.
            List<RuleChunkSearchRepository.ChunkVector> chunkVectors = computeChunkVectors(persisted.embeddingInputs());
            String activeModel = chunkEmbeddingService.activeModelId();

            return Objects.requireNonNull(
                    transactionTemplate.execute(status -> {
                        if (!chunkVectors.isEmpty()) {
                            ruleChunkSearchRepository.updateEmbeddings(chunkVectors);
                        }
                        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));
                        rulebook.setEmbeddingModel(activeModel);
                        return RulebookSummary.from(rulebookRepository.saveAndFlush(rulebook));
                    }),
                    "Rulebook embedding update transaction returned null"
            );
        } catch (RuntimeException e) {
            // Never delete the Markdown file or roll back Phase 1; callers can recover via re-embed.
            String causeMessage = (e.getMessage() != null && !e.getMessage().isBlank())
                    ? e.getMessage()
                    : e.getClass().getSimpleName();
            String message = "Rulebook " + rulebookId
                    + " saved without embeddings (retry via POST /api/rulebooks/" + rulebookId + "/re-embed): "
                    + causeMessage;
            log.warn(message, e);
            throw new RuntimeException(message, e);
        }
    }

    private List<ChunkEmbeddingService.ChunkEmbeddingInput> toEmbeddingInputs(List<RuleChunk> chunks) {
        return chunks.stream()
                .map(chunk -> new ChunkEmbeddingService.ChunkEmbeddingInput(
                        chunk.getId(),
                        chunk.getSectionPath(),
                        chunk.getContent()
                ))
                .toList();
    }

    private List<RuleChunkSearchRepository.ChunkVector> computeChunkVectors(
            List<ChunkEmbeddingService.ChunkEmbeddingInput> inputs
    ) {
        if (inputs.isEmpty()) {
            return List.of();
        }
        List<float[]> vectors = chunkEmbeddingService.embedChunks(inputs);
        List<RuleChunkSearchRepository.ChunkVector> chunkVectors = new ArrayList<>(inputs.size());
        for (int i = 0; i < inputs.size(); i++) {
            chunkVectors.add(new RuleChunkSearchRepository.ChunkVector(inputs.get(i).chunkId(), vectors.get(i)));
        }
        return chunkVectors;
    }

    private void notifyProgress(Consumer<ImportJobStatus> progressCallback, ImportJobStatus status) {
        if (progressCallback != null) {
            progressCallback.accept(status);
        }
    }

    private String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.strip();
    }

    private int resolveMaxPage(MarkdownDocumentParser.ParsedDocument parsed) {
        int maxPage = 0;
        for (MarkdownDocumentParser.ParsedSection section : parsed.sections()) {
            if (section.startPage() != null) {
                maxPage = Math.max(maxPage, section.startPage());
            }
            if (section.endPage() != null) {
                maxPage = Math.max(maxPage, section.endPage());
            }
        }
        return maxPage;
    }

    /**
     * Lists all ingested rulebooks, optionally filtered case-insensitively by game system.
     *
     * @param gameSystem optional game system filter; returns all rulebooks when {@code null} or blank
     * @return list of matching rulebook summaries
     */
    @Transactional(readOnly = true)
    public List<RulebookSummary> listRulebooks(String gameSystem) {
        List<Rulebook> books = (gameSystem == null || gameSystem.isBlank())
                ? rulebookRepository.findAll()
                : rulebookRepository.findByGameSystemIgnoreCase(gameSystem.strip());
        return books.stream()
                .map(RulebookSummary::from)
                .toList();
    }

    /**
     * Searches rule chunks using {@link SearchMode#HYBRID} ranking.
     *
     * @param rulebookId optional rulebook ID filter; searches across all rulebooks when {@code null}
     * @param query      search query text; must not be blank
     * @param page       0-based page index; defaults to {@code 0} when {@code null} or negative
     * @param maxResults maximum hits per page; defaults to {@code 10} and is capped at {@code 25}
     * @return paginated search results
     * @throws IllegalArgumentException if {@code query} is {@code null} or blank
     * @see #searchRules(Long, String, Integer, Integer, SearchMode)
     */
    @Transactional(readOnly = true)
    public RuleSearchResponse searchRules(Long rulebookId, String query, Integer page, Integer maxResults) {
        return searchRules(rulebookId, query, page, maxResults, SearchMode.HYBRID);
    }

    /**
     * Searches rule chunks using the requested {@link SearchMode} and pagination parameters.
     *
     * <p>In {@link SearchMode#HYBRID}, if the embedding model is disabled, query embedding is
     * skipped and search falls back gracefully to keyword ranking. In {@link SearchMode#SEMANTIC},
     * an active embedding model is required.
     *
     * @param rulebookId optional rulebook ID filter; searches across all rulebooks when {@code null}
     * @param query      search query text; must not be blank
     * @param page       0-based page index; clamped to {@code 0} when {@code null} or negative
     * @param maxResults maximum hits per page; defaults to {@code 10} when non-positive and capped at {@code 25}
     * @param mode       ranking strategy; defaults to {@link SearchMode#HYBRID} when {@code null}
     * @return paginated search results with hit scores and {@code hasMore} indicator
     * @throws IllegalArgumentException if {@code query} is {@code null} or blank
     * @throws IllegalStateException    if {@code mode} is {@link SearchMode#SEMANTIC} while embeddings are disabled
     */
    @Transactional(readOnly = true)
    public RuleSearchResponse searchRules(
            Long rulebookId,
            String query,
            Integer page,
            Integer maxResults,
            SearchMode mode
    ) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }

        SearchMode effectiveMode = (mode == null) ? SearchMode.HYBRID : mode;
        String normalizedQuery = query.strip();
        int safePage = (page == null || page < 0) ? 0 : page;
        int safeSize = clampPageSize(maxResults);

        float[] queryEmbedding = null;
        if (effectiveMode == SearchMode.SEMANTIC) {
            if (!chunkEmbeddingService.isEnabled()) {
                throw new IllegalStateException("Embedding model is disabled; SEMANTIC search is unavailable");
            }
            queryEmbedding = chunkEmbeddingService.embedQuery(normalizedQuery);
        } else if (effectiveMode == SearchMode.HYBRID && chunkEmbeddingService.isEnabled()) {
            // HYBRID degrades to keyword-only search when embeddings are disabled.
            queryEmbedding = chunkEmbeddingService.embedQuery(normalizedQuery);
        }

        List<FtsLanguage> activeFtsLanguages = (rulebookId != null)
                ? rulebookRepository.findLanguageById(rulebookId)
                        .map(lang -> List.of(FtsLanguage.resolveOrDefault(lang, FtsLanguage.ENGLISH)))
                        .orElseGet(List::of)
                : rulebookRepository.findDistinctLanguages().stream()
                        .map(lang -> FtsLanguage.resolveOrDefault(lang, FtsLanguage.ENGLISH))
                        .toList();

        RuleChunkSearchRepository.SearchPage result = ruleChunkSearchRepository.search(
                rulebookId,
                normalizedQuery,
                queryEmbedding,
                effectiveMode,
                safePage,
                safeSize,
                activeFtsLanguages
        );

        return new RuleSearchResponse(normalizedQuery, safePage, safeSize, result.hasMore(), result.hits());
    }

    /**
     * Updates the FTS language of an existing rulebook and re-indexes all of its chunks via the
     * database trigger without re-uploading the source document or re-embedding vectors.
     *
     * @param rulebookId identifier of the rulebook to update; must not be {@code null}
     * @param language   PostgreSQL FTS language name, ISO 639-1 code, or BCP-47 tag
     * @return updated summary of the rulebook
     * @throws IllegalArgumentException  if {@code rulebookId} is {@code null} or {@code language} is blank/unsupported
     * @throws RulebookNotFoundException if no rulebook exists for {@code rulebookId}
     */
    @Transactional
    public RulebookSummary updateRulebookLanguage(Long rulebookId, String language) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        FtsLanguage resolvedLanguage = FtsLanguage.parse(language);
        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));
        rulebook.setLanguage(resolvedLanguage.postgresConfig());
        rulebookRepository.saveAndFlush(rulebook);
        ruleChunkSearchRepository.updateFtsLanguage(rulebookId, resolvedLanguage);
        return RulebookSummary.from(rulebook);
    }

    /**
     * Regenerates all vector embeddings for a single rulebook using the active embedding model.
     *
     * <p>New vectors are computed outside any database transaction before existing vectors are
     * cleared and replaced in a short write transaction, so a failed re-embed neither holds a
     * database connection during API calls nor wipes existing embeddings.
     *
     * @param rulebookId identifier of the rulebook to re-embed; must not be {@code null}
     * @return summary of the re-embedding operation including active model ID and processed chunk count
     * @throws IllegalArgumentException  if {@code rulebookId} is {@code null}
     * @throws IllegalStateException     if the embedding model is disabled
     * @throws RulebookNotFoundException if no rulebook exists for {@code rulebookId}
     */
    public ReembedResult reembedRulebook(Long rulebookId) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        if (!chunkEmbeddingService.isEnabled()) {
            throw new IllegalStateException("Embedding model is disabled");
        }
        return reembedRulebookInternal(rulebookId);
    }

    /**
     * Regenerates vector embeddings across every ingested rulebook.
     *
     * <p>Each rulebook's new vectors are computed outside any database transaction before its
     * existing vectors are cleared and replaced in a short write transaction.
     *
     * @return per-rulebook re-embedding results in repository iteration order
     * @throws IllegalStateException if the embedding model is disabled
     */
    public List<ReembedResult> reembedAllRulebooks() {
        if (!chunkEmbeddingService.isEnabled()) {
            throw new IllegalStateException("Embedding model is disabled");
        }
        List<Long> rulebookIds = transactionTemplate.execute(status ->
                rulebookRepository.findAll().stream()
                        .map(Rulebook::getId)
                        .toList()
        );
        if (rulebookIds == null || rulebookIds.isEmpty()) {
            return List.of();
        }
        List<ReembedResult> results = new ArrayList<>(rulebookIds.size());
        for (Long rulebookId : rulebookIds) {
            results.add(reembedRulebookInternal(rulebookId));
        }
        return results;
    }

    private ReembedResult reembedRulebookInternal(Long rulebookId) {
        List<ChunkEmbeddingService.ChunkEmbeddingInput> inputs = transactionTemplate.execute(status -> {
            if (!rulebookRepository.existsById(rulebookId)) {
                throw new RulebookNotFoundException(rulebookId);
            }
            List<RuleChunk> chunks = ruleChunkRepository.findByRulebookIdOrderByChunkIndexAsc(rulebookId);
            return toEmbeddingInputs(chunks);
        });
        List<ChunkEmbeddingService.ChunkEmbeddingInput> safeInputs = inputs != null ? inputs : List.of();

        // Compute new vectors outside any DB transaction so API calls/retries never hold a connection
        // and failures leave existing embeddings intact.
        List<RuleChunkSearchRepository.ChunkVector> chunkVectors = computeChunkVectors(safeInputs);
        String activeModel = chunkEmbeddingService.activeModelId();

        return Objects.requireNonNull(
                transactionTemplate.execute(status -> {
                    Rulebook rulebook = rulebookRepository.findById(rulebookId)
                            .orElseThrow(() -> new RulebookNotFoundException(rulebookId));
                    // Clear old vectors only after new vectors succeeded so stale dimensions/partial data cannot remain.
                    ruleChunkSearchRepository.clearEmbeddings(rulebookId);
                    if (!chunkVectors.isEmpty()) {
                        ruleChunkSearchRepository.updateEmbeddings(chunkVectors);
                    }
                    rulebook.setEmbeddingModel(activeModel);
                    rulebookRepository.saveAndFlush(rulebook);
                    return new ReembedResult(rulebookId, activeModel, safeInputs.size());
                }),
                "Re-embed update transaction returned null"
        );
    }

    /**
     * Reads and returns the stored full Markdown source of a rulebook.
     *
     * @param rulebookId identifier of the rulebook; must not be {@code null}
     * @return response containing rulebook metadata, filename, and Markdown text
     * @throws IllegalArgumentException  if {@code rulebookId} is {@code null}
     * @throws RulebookNotFoundException if no rulebook exists for {@code rulebookId}
     */
    @Transactional(readOnly = true)
    public RulebookMarkdownResponse getMarkdown(Long rulebookId) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }

        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));

        String content = markdownStorageService.read(rulebook.getMarkdownFile());
        return new RulebookMarkdownResponse(
                rulebook.getId(),
                rulebook.getTitle(),
                rulebook.getMarkdownFile(),
                content
        );
    }

    /**
     * Retrieves the ordered table of contents for a rulebook using the default entry limit.
     *
     * @param rulebookId identifier of the rulebook; must not be {@code null}
     * @return table-of-contents response listing sections in document order
     * @throws IllegalArgumentException  if {@code rulebookId} is {@code null}
     * @throws RulebookNotFoundException if no rulebook exists for {@code rulebookId}
     */
    @Transactional(readOnly = true)
    public RulebookTocResponse getToc(Long rulebookId) {
        return getToc(rulebookId, null, null, null, null);
    }

    /**
     * Retrieves a filtered and bounded slice of a rulebook's ordered table of contents.
     *
     * @param rulebookId identifier of the rulebook; must not be {@code null}
     * @param query      optional case-insensitive substring filter matched against {@code title} and {@code sectionPath}
     * @param maxDepth   optional maximum heading depth (inclusive) when positive
     * @param limit      optional maximum number of entries to return (defaults to 100, clamped to 500)
     * @param offset     optional 0-based start offset into the filtered entries (defaults to 0)
     * @return table-of-contents response containing match totals, truncation flag, and ordered entries
     * @throws IllegalArgumentException  if {@code rulebookId} is {@code null}
     * @throws RulebookNotFoundException if no rulebook exists for {@code rulebookId}
     */
    @Transactional(readOnly = true)
    public RulebookTocResponse getToc(
            Long rulebookId,
            String query,
            Integer maxDepth,
            Integer limit,
            Integer offset
    ) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }

        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));

        String needle = (query == null || query.isBlank())
                ? null
                : query.strip().toLowerCase(Locale.ROOT);
        int effectiveMaxDepth = (maxDepth == null || maxDepth <= 0) ? Integer.MAX_VALUE : maxDepth;
        int safeOffset = (offset == null || offset < 0) ? 0 : offset;
        int safeLimit = (limit == null || limit <= 0) ? DEFAULT_TOC_LIMIT : Math.min(limit, MAX_TOC_LIMIT);

        List<RulebookSection> filtered = rulebookSectionRepository
                .findByRulebookIdOrderBySectionIndexAsc(rulebookId)
                .stream()
                .filter(section -> section.getLevel() <= effectiveMaxDepth)
                .filter(section -> needle == null || matchesTocQuery(section, needle))
                .toList();

        int totalEntries = filtered.size();
        List<TocEntryResponse> entries;
        if (safeOffset >= totalEntries) {
            entries = List.of();
        } else {
            int endExclusive = Math.min(safeOffset + safeLimit, totalEntries);
            entries = filtered.subList(safeOffset, endExclusive).stream()
                    .map(TocEntryResponse::from)
                    .toList();
        }
        boolean truncated = safeOffset + entries.size() < totalEntries;

        return new RulebookTocResponse(rulebook.getId(), rulebook.getTitle(), totalEntries, truncated, entries);
    }

    private boolean matchesTocQuery(RulebookSection section, String lowerNeedle) {
        String title = section.getTitle() != null ? section.getTitle().toLowerCase(Locale.ROOT) : "";
        String path = section.getSectionPath() != null ? section.getSectionPath().toLowerCase(Locale.ROOT) : "";
        return title.contains(lowerNeedle) || path.contains(lowerNeedle);
    }

    /**
     * Retrieves a section's reconstructed content using the default character limit, optionally
     * including all nested child subsections.
     *
     * @param rulebookId         identifier of the parent rulebook; must not be {@code null}
     * @param sectionId          identifier of the target section; must not be {@code null}
     * @param includeSubsections {@code true} to include following child sections until the next
     *                           sibling or higher-level heading
     * @return section metadata, spanned page range, pagination state, and joined chunk content
     * @throws IllegalArgumentException         if {@code rulebookId} or {@code sectionId} is {@code null}
     * @throws RulebookNotFoundException        if no rulebook exists for {@code rulebookId}
     * @throws RulebookSectionNotFoundException if {@code sectionId} does not belong to {@code rulebookId}
     */
    @Transactional(readOnly = true)
    public RuleSectionResponse getSection(Long rulebookId, Long sectionId, boolean includeSubsections) {
        return getSection(rulebookId, sectionId, includeSubsections, null, null);
    }

    /**
     * Retrieves a bounded page of a section's reconstructed content, optionally including all
     * nested child subsections.
     *
     * <p>Splits strictly at chunk boundaries. When {@code offsetChunks} is within range, at least
     * one chunk is always returned so callers make forward progress even if a single chunk exceeds
     * {@code maxChars}.
     *
     * @param rulebookId         identifier of the parent rulebook; must not be {@code null}
     * @param sectionId          identifier of the target section; must not be {@code null}
     * @param includeSubsections {@code true} to include following child sections until the next
     *                           sibling or higher-level heading
     * @param maxChars           optional soft character cap per response (defaults to 12000, clamped to 50000)
     * @param offsetChunks       optional 0-based chunk offset into the section's chunks (defaults to 0)
     * @return section metadata, spanned page range, pagination state, and joined chunk content
     * @throws IllegalArgumentException         if {@code rulebookId} or {@code sectionId} is {@code null}
     * @throws RulebookNotFoundException        if no rulebook exists for {@code rulebookId}
     * @throws RulebookSectionNotFoundException if {@code sectionId} does not belong to {@code rulebookId}
     */
    @Transactional(readOnly = true)
    public RuleSectionResponse getSection(
            Long rulebookId,
            Long sectionId,
            boolean includeSubsections,
            Integer maxChars,
            Integer offsetChunks
    ) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        if (sectionId == null) {
            throw new IllegalArgumentException("sectionId must not be null");
        }

        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));

        RulebookSection target = rulebookSectionRepository.findByIdAndRulebookId(sectionId, rulebookId)
                .orElseThrow(() -> new RulebookSectionNotFoundException(rulebookId, sectionId));

        List<Long> includedSectionIds = new ArrayList<>();
        Integer startPage = target.getStartPage();
        Integer endPage = target.getEndPage();

        if (!includeSubsections) {
            includedSectionIds.add(target.getId());
        } else {
            // Walk sections in document order from target until a sibling or higher-level heading ends the subtree.
            List<RulebookSection> allSections =
                    rulebookSectionRepository.findByRulebookIdOrderBySectionIndexAsc(rulebookId);
            boolean collecting = false;
            for (RulebookSection candidate : allSections) {
                if (!collecting) {
                    if (candidate.getId().equals(target.getId())) {
                        collecting = true;
                        includedSectionIds.add(candidate.getId());
                    }
                    continue;
                }
                if (candidate.getLevel() <= target.getLevel()) {
                    break;
                }
                includedSectionIds.add(candidate.getId());
                if (candidate.getStartPage() != null) {
                    startPage = startPage == null
                            ? candidate.getStartPage()
                            : Math.min(startPage, candidate.getStartPage());
                }
                if (candidate.getEndPage() != null) {
                    endPage = endPage == null
                            ? candidate.getEndPage()
                            : Math.max(endPage, candidate.getEndPage());
                }
            }
            if (includedSectionIds.isEmpty()) {
                includedSectionIds.add(target.getId());
            }
        }

        List<RuleChunk> allChunks = ruleChunkRepository
                .findByRulebookIdAndSectionIdInOrderByChunkIndexAsc(rulebookId, includedSectionIds);
        int totalChunks = allChunks.size();
        int safeOffset = (offsetChunks == null || offsetChunks < 0) ? 0 : offsetChunks;
        int safeMaxChars = (maxChars == null || maxChars <= 0)
                ? DEFAULT_SECTION_MAX_CHARS
                : Math.min(maxChars, MAX_SECTION_MAX_CHARS);

        StringBuilder contentBuilder = new StringBuilder();
        int returnedChunks = 0;
        for (int i = safeOffset; i < totalChunks; i++) {
            String chunkContent = allChunks.get(i).getContent();
            if (returnedChunks > 0 && contentBuilder.length() + 2 + chunkContent.length() > safeMaxChars) {
                break;
            }
            if (returnedChunks > 0) {
                contentBuilder.append("\n\n");
            }
            contentBuilder.append(chunkContent);
            returnedChunks++;
        }

        int endExclusive = safeOffset + returnedChunks;
        boolean truncated = safeOffset < totalChunks && endExclusive < totalChunks;
        Integer nextOffsetChunks = truncated ? endExclusive : null;

        return new RuleSectionResponse(
                rulebook.getId(),
                rulebook.getTitle(),
                target.getId(),
                target.getLevel(),
                target.getTitle(),
                target.getSectionPath(),
                startPage,
                endPage,
                totalChunks,
                returnedChunks,
                safeOffset,
                truncated,
                nextOffsetChunks,
                contentBuilder.toString()
        );
    }

    /**
     * Retrieves a single rule chunk along with up to {@code context} neighboring chunks before and after it.
     *
     * @param rulebookId identifier of the parent rulebook; must not be {@code null}
     * @param chunkId    identifier of the target chunk; must not be {@code null}
     * @param context    number of adjacent chunks to include on each side; non-positive or {@code null}
     *                   returns no neighbors, and values above {@code 3} are clamped to {@code 3}
     * @return chunk details and ordered before/after context lists
     * @throws IllegalArgumentException       if {@code rulebookId} or {@code chunkId} is {@code null}
     * @throws RulebookNotFoundException      if no rulebook exists for {@code rulebookId}
     * @throws RuleChunkNotFoundException     if {@code chunkId} does not belong to {@code rulebookId}
     */
    @Transactional(readOnly = true)
    public RuleChunkResponse getChunk(Long rulebookId, Long chunkId, Integer context) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        if (chunkId == null) {
            throw new IllegalArgumentException("chunkId must not be null");
        }

        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));

        RuleChunk target = ruleChunkRepository.findByIdAndRulebookId(chunkId, rulebookId)
                .orElseThrow(() -> new RuleChunkNotFoundException(rulebookId, chunkId));

        int safeContext = (context == null || context <= 0) ? 0 : Math.min(context, MAX_CHUNK_CONTEXT);
        List<RuleChunkContextItem> before = new ArrayList<>();
        List<RuleChunkContextItem> after = new ArrayList<>();

        if (safeContext > 0) {
            // Fetch surrounding window in a single range query and partition around the target chunk index.
            int startIndex = Math.max(0, target.getChunkIndex() - safeContext);
            int endIndex = target.getChunkIndex() + safeContext;
            List<RuleChunk> neighbors = ruleChunkRepository
                    .findByRulebookIdAndChunkIndexBetweenOrderByChunkIndexAsc(rulebookId, startIndex, endIndex);
            for (RuleChunk neighbor : neighbors) {
                if (neighbor.getChunkIndex() < target.getChunkIndex()) {
                    before.add(RuleChunkContextItem.from(neighbor));
                } else if (neighbor.getChunkIndex() > target.getChunkIndex()) {
                    after.add(RuleChunkContextItem.from(neighbor));
                }
            }
        }

        return new RuleChunkResponse(
                rulebook.getId(),
                rulebook.getTitle(),
                target.getId(),
                target.getChunkIndex(),
                target.getSection() != null ? target.getSection().getId() : null,
                target.getSectionTitle(),
                target.getSectionPath(),
                target.getPageNumber(),
                target.getContent(),
                before,
                after
        );
    }

    /**
     * Deletes a rulebook, its cascading sections and chunks, and its stored Markdown file.
     *
     * @param rulebookId identifier of the rulebook to delete; must not be {@code null}
     * @throws IllegalArgumentException  if {@code rulebookId} is {@code null}
     * @throws RulebookNotFoundException if no rulebook exists for {@code rulebookId}
     */
    @Transactional
    public void deleteRulebook(Long rulebookId) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));
        String markdownFile = rulebook.getMarkdownFile();
        rulebookRepository.delete(rulebook);
        // Flush DB deletion before removing the disk file so DB constraint failures do not leave a broken reference.
        rulebookRepository.flush();
        markdownStorageService.deleteIfExists(markdownFile);
    }

    private int clampPageSize(Integer maxResults) {
        if (maxResults == null || maxResults <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(maxResults, MAX_PAGE_SIZE);
    }

    private record SectionMapping(RulebookSection entity, MarkdownDocumentParser.ParsedSection parsed) {}

    private record PersistedRulebook(
            Long rulebookId,
            RulebookSummary summary,
            List<ChunkEmbeddingService.ChunkEmbeddingInput> embeddingInputs
    ) {}
}
