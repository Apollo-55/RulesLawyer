package io.github.apollo55.ruleslawyer.rulebook.service;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;
import io.github.apollo55.ruleslawyer.rulebook.domain.Rulebook;
import io.github.apollo55.ruleslawyer.rulebook.domain.RulebookSection;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Application service coordinating rulebook ingestion, Markdown storage, hierarchical section
 * and chunk retrieval, hybrid/keyword/semantic search, embedding management, and deletion.
 */
@Service
public class RulebookService {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 25;
    private static final int MAX_CHUNK_CONTEXT = 3;

    private final RulebookRepository rulebookRepository;
    private final RuleChunkRepository ruleChunkRepository;
    private final RulebookSectionRepository rulebookSectionRepository;
    private final RuleChunkSearchRepository ruleChunkSearchRepository;
    private final RulebookExtractor rulebookExtractor;
    private final MarkdownDocumentParser markdownDocumentParser;
    private final MarkdownStorageService markdownStorageService;
    private final ChunkEmbeddingService chunkEmbeddingService;
    private final SearchProperties searchProperties;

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
            SearchProperties searchProperties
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
    }

    /**
     * Extracts Markdown from a PDF upload using the configured default FTS language.
     *
     * @see #importRulebook(String, String, byte[], String)
     */
    @Transactional
    public RulebookSummary importRulebook(String title, String gameSystem, byte[] pdfBytes) {
        return importRulebook(title, gameSystem, pdfBytes, null);
    }

    /**
     * Extracts Markdown from a PDF upload, parses sections and chunks, persists the rulebook,
     * writes the Markdown file to disk, and generates chunk embeddings if an embedding model is active.
     *
     * @param title      display title of the rulebook; must not be blank
     * @param gameSystem tabletop system name (e.g. {@code "D&D 5e"}); must not be blank
     * @param pdfBytes   raw PDF document bytes; must not be {@code null} or empty
     * @param language   optional PostgreSQL FTS language, ISO code, or BCP-47 tag (defaults to configured default)
     * @return summary of the newly ingested rulebook
     * @throws IllegalArgumentException if any required argument is blank/empty or {@code language} is unsupported
     * @throws InvalidPdfException      if PDF validation or Markdown extraction fails
     */
    @Transactional
    public RulebookSummary importRulebook(String title, String gameSystem, byte[] pdfBytes, String language) {
        String normalizedTitle = requireNonBlank(title, "title");
        String normalizedSystem = requireNonBlank(gameSystem, "gameSystem");
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new IllegalArgumentException("pdfBytes must not be empty");
        }
        FtsLanguage resolvedLanguage = FtsLanguage.resolveOrDefault(
                language, searchProperties.resolveDefaultFtsLanguage()
        );

        RulebookExtractor.ExtractedDocument extracted = rulebookExtractor.extract(pdfBytes);
        MarkdownDocumentParser.ParsedDocument parsed =
                markdownDocumentParser.parse(extracted.markdown(), normalizedTitle);
        return persistMarkdownRulebook(
                normalizedTitle,
                normalizedSystem,
                resolvedLanguage,
                extracted.totalPages(),
                extracted.markdown(),
                parsed
        );
    }

    /**
     * Parses and imports pre-extracted Markdown text using the configured default FTS language.
     *
     * @see #importMarkdownRulebook(String, String, String, String)
     */
    @Transactional
    public RulebookSummary importMarkdownRulebook(String title, String gameSystem, String markdown) {
        return importMarkdownRulebook(title, gameSystem, markdown, null);
    }

    /**
     * Parses and imports pre-extracted Markdown text as a rulebook, deriving the page count from
     * embedded page markers when present.
     *
     * @param title      display title of the rulebook; must not be blank
     * @param gameSystem tabletop system name; must not be blank
     * @param markdown   Markdown text to parse and store; must not be blank or contain NUL bytes
     * @param language   optional PostgreSQL FTS language, ISO code, or BCP-47 tag (defaults to configured default)
     * @return summary of the newly ingested rulebook
     * @throws IllegalArgumentException if any required argument is blank, {@code markdown} contains binary NUL bytes,
     *                                  or {@code language} is unsupported
     */
    @Transactional
    public RulebookSummary importMarkdownRulebook(String title, String gameSystem, String markdown, String language) {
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

        MarkdownDocumentParser.ParsedDocument parsed =
                markdownDocumentParser.parse(markdown, normalizedTitle);
        int pageCount = resolveMaxPage(parsed);
        return persistMarkdownRulebook(normalizedTitle, normalizedSystem, resolvedLanguage, pageCount, markdown, parsed);
    }

    /**
     * Persists the rulebook hierarchy, stores its Markdown snapshot on disk with compensating
     * cleanup on failure, and populates chunk embeddings when enabled.
     */
    private RulebookSummary persistMarkdownRulebook(
            String normalizedTitle,
            String normalizedSystem,
            FtsLanguage resolvedLanguage,
            int pageCount,
            String markdown,
            MarkdownDocumentParser.ParsedDocument parsed
    ) {
        String ftsLanguageConfig = resolvedLanguage.postgresConfig();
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

            // Flush chunks before embedding so each RuleChunk has its database ID for native vector updates.
            saved = rulebookRepository.saveAndFlush(saved);
            if (chunkEmbeddingService.isEnabled()) {
                embedAndStoreChunks(saved, saved.getChunks());
            }
            return RulebookSummary.from(saved);
        } catch (RuntimeException e) {
            // Compensate for the filesystem write since DB rollback will not remove the saved file.
            markdownStorageService.deleteIfExists(markdownFile);
            throw e;
        }
    }

    private String embedAndStoreChunks(Rulebook rulebook, List<RuleChunk> chunks) {
        if (!chunks.isEmpty()) {
            List<ChunkEmbeddingService.ChunkEmbeddingInput> inputs = chunks.stream()
                    .map(chunk -> new ChunkEmbeddingService.ChunkEmbeddingInput(
                            chunk.getId(),
                            chunk.getSectionPath(),
                            chunk.getContent()
                    ))
                    .toList();
            List<float[]> vectors = chunkEmbeddingService.embedChunks(inputs);
            List<RuleChunkSearchRepository.ChunkVector> chunkVectors = new ArrayList<>(chunks.size());
            for (int i = 0; i < chunks.size(); i++) {
                chunkVectors.add(new RuleChunkSearchRepository.ChunkVector(chunks.get(i).getId(), vectors.get(i)));
            }
            ruleChunkSearchRepository.updateEmbeddings(chunkVectors);
        }
        String activeModel = chunkEmbeddingService.activeModelId();
        rulebook.setEmbeddingModel(activeModel);
        rulebookRepository.saveAndFlush(rulebook);
        return activeModel;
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
     * Clears and regenerates all vector embeddings for a single rulebook using the active embedding model.
     *
     * @param rulebookId identifier of the rulebook to re-embed; must not be {@code null}
     * @return summary of the re-embedding operation including active model ID and processed chunk count
     * @throws IllegalArgumentException  if {@code rulebookId} is {@code null}
     * @throws IllegalStateException     if the embedding model is disabled
     * @throws RulebookNotFoundException if no rulebook exists for {@code rulebookId}
     */
    @Transactional
    public ReembedResult reembedRulebook(Long rulebookId) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        if (!chunkEmbeddingService.isEnabled()) {
            throw new IllegalStateException("Embedding model is disabled");
        }
        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));
        return reembedRulebookInternal(rulebook);
    }

    /**
     * Clears and regenerates vector embeddings across every ingested rulebook.
     *
     * @return per-rulebook re-embedding results in repository iteration order
     * @throws IllegalStateException if the embedding model is disabled
     */
    @Transactional
    public List<ReembedResult> reembedAllRulebooks() {
        if (!chunkEmbeddingService.isEnabled()) {
            throw new IllegalStateException("Embedding model is disabled");
        }
        List<Rulebook> rulebooks = rulebookRepository.findAll();
        List<ReembedResult> results = new ArrayList<>(rulebooks.size());
        for (Rulebook rulebook : rulebooks) {
            results.add(reembedRulebookInternal(rulebook));
        }
        return results;
    }

    private ReembedResult reembedRulebookInternal(Rulebook rulebook) {
        List<RuleChunk> chunks = ruleChunkRepository.findByRulebookIdOrderByChunkIndexAsc(rulebook.getId());
        // Clear old vectors first so partial/stale embeddings do not remain if chunking or model dimensions changed.
        ruleChunkSearchRepository.clearEmbeddings(rulebook.getId());
        String modelId = embedAndStoreChunks(rulebook, chunks);
        return new ReembedResult(rulebook.getId(), modelId, chunks.size());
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
     * Retrieves the ordered table of contents for a rulebook.
     *
     * @param rulebookId identifier of the rulebook; must not be {@code null}
     * @return table-of-contents response listing sections in document order
     * @throws IllegalArgumentException  if {@code rulebookId} is {@code null}
     * @throws RulebookNotFoundException if no rulebook exists for {@code rulebookId}
     */
    @Transactional(readOnly = true)
    public RulebookTocResponse getToc(Long rulebookId) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }

        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));

        List<TocEntryResponse> entries = rulebookSectionRepository
                .findByRulebookIdOrderBySectionIndexAsc(rulebookId)
                .stream()
                .map(TocEntryResponse::from)
                .toList();

        return new RulebookTocResponse(rulebook.getId(), rulebook.getTitle(), entries);
    }

    /**
     * Retrieves a section's reconstructed content, optionally including all nested child subsections.
     *
     * @param rulebookId         identifier of the parent rulebook; must not be {@code null}
     * @param sectionId          identifier of the target section; must not be {@code null}
     * @param includeSubsections {@code true} to include following child sections until the next
     *                           sibling or higher-level heading
     * @return section metadata, spanned page range, and joined chunk content
     * @throws IllegalArgumentException         if {@code rulebookId} or {@code sectionId} is {@code null}
     * @throws RulebookNotFoundException        if no rulebook exists for {@code rulebookId}
     * @throws RulebookSectionNotFoundException if {@code sectionId} does not belong to {@code rulebookId}
     */
    @Transactional(readOnly = true)
    public RuleSectionResponse getSection(Long rulebookId, Long sectionId, boolean includeSubsections) {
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

        String content = ruleChunkRepository
                .findByRulebookIdAndSectionIdInOrderByChunkIndexAsc(rulebookId, includedSectionIds)
                .stream()
                .map(RuleChunk::getContent)
                .collect(Collectors.joining("\n\n"));

        return new RuleSectionResponse(
                rulebook.getId(),
                rulebook.getTitle(),
                target.getId(),
                target.getLevel(),
                target.getTitle(),
                target.getSectionPath(),
                startPage,
                endPage,
                content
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
}
