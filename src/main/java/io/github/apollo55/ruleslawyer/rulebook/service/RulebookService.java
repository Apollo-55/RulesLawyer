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

    public RulebookService(
            RulebookRepository rulebookRepository,
            RuleChunkRepository ruleChunkRepository,
            RulebookSectionRepository rulebookSectionRepository,
            RuleChunkSearchRepository ruleChunkSearchRepository,
            RulebookExtractor rulebookExtractor,
            MarkdownDocumentParser markdownDocumentParser,
            MarkdownStorageService markdownStorageService,
            ChunkEmbeddingService chunkEmbeddingService
    ) {
        this.rulebookRepository = rulebookRepository;
        this.ruleChunkRepository = ruleChunkRepository;
        this.rulebookSectionRepository = rulebookSectionRepository;
        this.ruleChunkSearchRepository = ruleChunkSearchRepository;
        this.rulebookExtractor = rulebookExtractor;
        this.markdownDocumentParser = markdownDocumentParser;
        this.markdownStorageService = markdownStorageService;
        this.chunkEmbeddingService = chunkEmbeddingService;
    }

    @Transactional
    public RulebookSummary importRulebook(String title, String gameSystem, byte[] pdfBytes) {
        String normalizedTitle = requireNonBlank(title, "title");
        String normalizedSystem = requireNonBlank(gameSystem, "gameSystem");
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new IllegalArgumentException("pdfBytes must not be empty");
        }

        RulebookExtractor.ExtractedDocument extracted = rulebookExtractor.extract(pdfBytes);
        MarkdownDocumentParser.ParsedDocument parsed =
                markdownDocumentParser.parse(extracted.markdown(), normalizedTitle);
        return persistMarkdownRulebook(
                normalizedTitle,
                normalizedSystem,
                extracted.totalPages(),
                extracted.markdown(),
                parsed
        );
    }

    @Transactional
    public RulebookSummary importMarkdownRulebook(String title, String gameSystem, String markdown) {
        String normalizedTitle = requireNonBlank(title, "title");
        String normalizedSystem = requireNonBlank(gameSystem, "gameSystem");
        if (markdown == null || markdown.isBlank()) {
            throw new IllegalArgumentException("markdown must not be blank");
        }
        if (markdown.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("markdown must not contain binary data");
        }

        MarkdownDocumentParser.ParsedDocument parsed =
                markdownDocumentParser.parse(markdown, normalizedTitle);
        int pageCount = resolveMaxPage(parsed);
        return persistMarkdownRulebook(normalizedTitle, normalizedSystem, pageCount, markdown, parsed);
    }

    private RulebookSummary persistMarkdownRulebook(
            String normalizedTitle,
            String normalizedSystem,
            int pageCount,
            String markdown,
            MarkdownDocumentParser.ParsedDocument parsed
    ) {
        Rulebook rulebook = new Rulebook(normalizedTitle, normalizedSystem, pageCount);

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
                            parsedChunk.content()
                    ));
                }
            }

            saved = rulebookRepository.saveAndFlush(saved);
            if (chunkEmbeddingService.isEnabled()) {
                embedAndStoreChunks(saved, saved.getChunks());
            }
            return RulebookSummary.from(saved);
        } catch (RuntimeException e) {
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

    @Transactional(readOnly = true)
    public List<RulebookSummary> listRulebooks(String gameSystem) {
        List<Rulebook> books = (gameSystem == null || gameSystem.isBlank())
                ? rulebookRepository.findAll()
                : rulebookRepository.findByGameSystemIgnoreCase(gameSystem.strip());
        return books.stream()
                .map(RulebookSummary::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public RuleSearchResponse searchRules(Long rulebookId, String query, Integer page, Integer maxResults) {
        return searchRules(rulebookId, query, page, maxResults, SearchMode.HYBRID);
    }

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
            queryEmbedding = chunkEmbeddingService.embedQuery(normalizedQuery);
        }

        RuleChunkSearchRepository.SearchPage result = ruleChunkSearchRepository.search(
                rulebookId,
                normalizedQuery,
                queryEmbedding,
                effectiveMode,
                safePage,
                safeSize
        );

        return new RuleSearchResponse(normalizedQuery, safePage, safeSize, result.hasMore(), result.hits());
    }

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
        ruleChunkSearchRepository.clearEmbeddings(rulebook.getId());
        String modelId = embedAndStoreChunks(rulebook, chunks);
        return new ReembedResult(rulebook.getId(), modelId, chunks.size());
    }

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

    @Transactional
    public void deleteRulebook(Long rulebookId) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new RulebookNotFoundException(rulebookId));
        String markdownFile = rulebook.getMarkdownFile();
        rulebookRepository.delete(rulebook);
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
