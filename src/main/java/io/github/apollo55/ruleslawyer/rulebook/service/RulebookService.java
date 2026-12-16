package io.github.apollo55.ruleslawyer.rulebook.service;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;
import io.github.apollo55.ruleslawyer.rulebook.domain.Rulebook;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulePageResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchHit;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.repository.RuleChunkRepository;
import io.github.apollo55.ruleslawyer.rulebook.repository.RulebookRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class RulebookService {

    private static final int DEFAULT_PAGE_SIZE = 10;
    private static final int MAX_PAGE_SIZE = 25;

    private final RulebookRepository rulebookRepository;
    private final RuleChunkRepository ruleChunkRepository;
    private final PdfExtractionService pdfExtractionService;
    private final TextChunker textChunker;

    public RulebookService(
            RulebookRepository rulebookRepository,
            RuleChunkRepository ruleChunkRepository,
            PdfExtractionService pdfExtractionService,
            TextChunker textChunker
    ) {
        this.rulebookRepository = rulebookRepository;
        this.ruleChunkRepository = ruleChunkRepository;
        this.pdfExtractionService = pdfExtractionService;
        this.textChunker = textChunker;
    }

    @Transactional
    public RulebookSummary importRulebook(String title, String gameSystem, byte[] pdfBytes) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title must not be blank");
        }
        if (gameSystem == null || gameSystem.isBlank()) {
            throw new IllegalArgumentException("gameSystem must not be blank");
        }
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new IllegalArgumentException("pdfBytes must not be empty");
        }

        PdfExtractionService.ExtractedPdf extracted = pdfExtractionService.extract(pdfBytes);
        Rulebook rulebook = new Rulebook(title.strip(), gameSystem.strip(), extracted.totalPages());

        for (PdfExtractionService.PageText page : extracted.pages()) {
            List<String> pageChunks = textChunker.chunk(page.text());
            for (int i = 0; i < pageChunks.size(); i++) {
                rulebook.addChunk(new RuleChunk(page.pageNumber(), i, pageChunks.get(i)));
            }
        }

        Rulebook saved = rulebookRepository.save(rulebook);
        return RulebookSummary.from(saved);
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
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }

        int safePage = (page == null || page < 0) ? 0 : page;
        int safeSize = clampPageSize(maxResults);

        Slice<RuleChunk> slice = ruleChunkRepository.searchByContent(
                rulebookId,
                query.strip(),
                PageRequest.of(safePage, safeSize)
        );

        List<RuleSearchHit> hits = slice.getContent().stream()
                .map(RuleSearchHit::from)
                .toList();

        return new RuleSearchResponse(query.strip(), safePage, safeSize, slice.hasNext(), hits);
    }

    @Transactional(readOnly = true)
    public RulePageResponse getPage(Long rulebookId, int pageNumber) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        if (pageNumber < 1) {
            throw new IllegalArgumentException("pageNumber must be >= 1");
        }

        Rulebook rulebook = rulebookRepository.findById(rulebookId)
                .orElseThrow(() -> new IllegalArgumentException("Rulebook not found: " + rulebookId));

        List<RuleChunk> chunks = ruleChunkRepository
                .findByRulebookIdAndPageNumberOrderByChunkIndexAsc(rulebookId, pageNumber);

        String fullPageContent = chunks.stream()
                .map(RuleChunk::getContent)
                .collect(Collectors.joining("\n\n"));

        return new RulePageResponse(rulebook.getId(), rulebook.getTitle(), pageNumber, fullPageContent);
    }

    @Transactional
    public void deleteRulebook(Long rulebookId) {
        if (!rulebookRepository.existsById(rulebookId)) {
            throw new IllegalArgumentException("Rulebook not found: " + rulebookId);
        }
        rulebookRepository.deleteById(rulebookId);
    }

    private int clampPageSize(Integer maxResults) {
        if (maxResults == null || maxResults <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(maxResults, MAX_PAGE_SIZE);
    }
}
