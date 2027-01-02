package io.github.apollo55.ruleslawyer.rulebook.web;

import io.github.apollo55.ruleslawyer.rulebook.dto.ImportJobResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.ReembedResult;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSectionResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookMarkdownResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookTocResponse;
import io.github.apollo55.ruleslawyer.rulebook.service.ImportJobNotFoundException;
import io.github.apollo55.ruleslawyer.rulebook.service.ImportJobService;
import io.github.apollo55.ruleslawyer.rulebook.service.InvalidPdfException;
import io.github.apollo55.ruleslawyer.rulebook.service.RuleChunkNotFoundException;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookExtractor;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookNotFoundException;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookSectionNotFoundException;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookService;
import io.github.apollo55.ruleslawyer.rulebook.service.SearchMode;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * REST controller exposing HTTP endpoints under {@code /api/rulebooks} for uploading,
 * searching, inspecting, re-embedding, and deleting tabletop RPG rulebooks.
 *
 * <p>Domain and validation failures are translated into RFC 7807 {@link ProblemDetail}
 * responses via local {@code @ExceptionHandler} methods.
 */
@RestController
@RequestMapping("/api/rulebooks")
@Validated
public class RulebookController {

    private static final MediaType TEXT_MARKDOWN_UTF8 = MediaType.parseMediaType("text/markdown;charset=UTF-8");

    private final RulebookService rulebookService;
    private final ImportJobService importJobService;

    /**
     * Creates a controller delegating rulebook operations to {@link RulebookService} and
     * asynchronous ingestion jobs to {@link ImportJobService}.
     *
     * @param rulebookService  service backing rulebook ingestion, search, and retrieval
     * @param importJobService service managing background import jobs and status queries
     */
    public RulebookController(RulebookService rulebookService, ImportJobService importJobService) {
        this.rulebookService = rulebookService;
        this.importJobService = importJobService;
    }

    /**
     * Imports a rulebook from a multipart PDF ({@code .pdf}) or UTF-8 Markdown
     * ({@code .md}, {@code .markdown}) upload.
     *
     * @param file          uploaded rulebook file
     * @param title         human-readable title for the rulebook; must not be blank
     * @param gameSystem    tabletop RPG system name (e.g. {@code "D&D 5e"}); must not be blank
     * @param language      optional FTS language (e.g. {@code "german"}, {@code "de"}, {@code "english"}, {@code "simple"})
     * @param async         optional override controlling asynchronous execution; defaults to {@code true} for PDF uploads
     *                      (HTTP 202 Accepted with a {@code Location} header) and {@code false} for Markdown uploads
     *                      (HTTP 201 Created). Pass {@code async=false} for synchronous PDF import or {@code async=true} for async Markdown import
     * @param extractor     optional PDF extractor backend override (any registered backend, e.g.
     *                      {@code opendataloader}, {@code docling}, or {@code mistral-ocr})
     * @param readingOrder  optional OpenDataLoader reading order override ({@code xycut} or {@code off})
     * @param useStructTree optional OpenDataLoader structure-tree override
     * @return {@link RulebookSummary} (201 Created) when synchronous, or {@link ImportJobResponse} (202 Accepted) when async
     * @throws IllegalArgumentException if the file format is unsupported, {@code language}/{@code extractor}/{@code readingOrder}
     *                                  is invalid, or a Markdown upload is not valid UTF-8
     * @throws UncheckedIOException     if reading bytes from {@code file} fails
     * @throws InvalidPdfException      if an uploaded PDF is malformed or has no pages
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadRulebook(
            @RequestParam("file") MultipartFile file,
            @RequestParam("title") @NotBlank String title,
            @RequestParam("gameSystem") @NotBlank String gameSystem,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "async", required = false) Boolean async,
            @RequestParam(value = "extractor", required = false) String extractor,
            @RequestParam(value = "readingOrder", required = false) String readingOrder,
            @RequestParam(value = "useStructTree", required = false) Boolean useStructTree
    ) {
        try {
            byte[] bytes = file.getBytes();
            // Normalize filename and strip MIME parameters (e.g. "; charset=utf-8") before format detection.
            String fileName = file.getOriginalFilename() == null
                    ? ""
                    : file.getOriginalFilename().strip().toLowerCase(Locale.ROOT);
            String contentType = baseContentType(file.getContentType());

            // Check Markdown first so .md uploads with generic MIME types are decoded strictly as UTF-8.
            if (isMarkdownUpload(fileName, contentType)) {
                String markdown = decodeUtf8Strict(bytes);
                if (Boolean.TRUE.equals(async)) {
                    ImportJobResponse job = importJobService.submitMarkdownImport(title, gameSystem, markdown, language);
                    return ResponseEntity.accepted()
                            .location(URI.create("/api/rulebooks/jobs/" + job.jobId()))
                            .body(job);
                }
                RulebookSummary summary = rulebookService.importMarkdownRulebook(title, gameSystem, markdown, language);
                return ResponseEntity.status(HttpStatus.CREATED).body(summary);
            }
            if (isPdfUpload(fileName, contentType, bytes)) {
                RulebookExtractor.ExtractionOptions extractionOptions =
                        new RulebookExtractor.ExtractionOptions(extractor, readingOrder, useStructTree);
                boolean runAsync = async == null || async;
                if (runAsync) {
                    ImportJobResponse job = importJobService.submitPdfImport(
                            title, gameSystem, bytes, language, extractionOptions
                    );
                    return ResponseEntity.accepted()
                            .location(URI.create("/api/rulebooks/jobs/" + job.jobId()))
                            .body(job);
                }
                RulebookSummary summary = rulebookService.importRulebook(
                        title, gameSystem, bytes, language, extractionOptions, null
                );
                return ResponseEntity.status(HttpStatus.CREATED).body(summary);
            }
            throw new IllegalArgumentException("Unsupported file type: upload a PDF (.pdf) or Markdown (.md) file");
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read uploaded file", e);
        }
    }

    /**
     * Imports a rulebook directly from a raw Markdown request body.
     *
     * @param title      human-readable title for the rulebook; must not be blank
     * @param gameSystem tabletop RPG system name; must not be blank
     * @param language   optional FTS language (e.g. {@code "german"}, {@code "de"}, {@code "english"}, {@code "simple"})
     * @param async      {@code true} to enqueue a background import job and return HTTP 202 with a {@code Location} header;
     *                   {@code false} (default) to import synchronously and return HTTP 201
     * @param markdown   raw Markdown document content
     * @return {@link RulebookSummary} (201 Created) when synchronous, or {@link ImportJobResponse} (202 Accepted) when async
     * @throws IllegalArgumentException if {@code title}, {@code gameSystem}, {@code language}, or {@code markdown} is invalid
     */
    @PostMapping(consumes = {"text/markdown", "text/x-markdown"})
    public ResponseEntity<?> uploadMarkdownRulebook(
            @RequestParam("title") @NotBlank String title,
            @RequestParam("gameSystem") @NotBlank String gameSystem,
            @RequestParam(value = "language", required = false) String language,
            @RequestParam(value = "async", defaultValue = "false") boolean async,
            @RequestBody String markdown
    ) {
        if (async) {
            ImportJobResponse job = importJobService.submitMarkdownImport(title, gameSystem, markdown, language);
            return ResponseEntity.accepted()
                    .location(URI.create("/api/rulebooks/jobs/" + job.jobId()))
                    .body(job);
        }
        RulebookSummary summary = rulebookService.importMarkdownRulebook(title, gameSystem, markdown, language);
        return ResponseEntity.status(HttpStatus.CREATED).body(summary);
    }

    /**
     * Lists tracked asynchronous import jobs ordered newest-first.
     *
     * @return list of import job status snapshots
     */
    @GetMapping("/jobs")
    public List<ImportJobResponse> listImportJobs() {
        return importJobService.listJobs();
    }

    /**
     * Returns the current status and outcome of a specific asynchronous import job.
     *
     * @param jobId unique identifier of the import job
     * @return current job snapshot
     * @throws ImportJobNotFoundException if no job exists with {@code jobId}
     */
    @GetMapping("/jobs/{jobId}")
    public ImportJobResponse getImportJob(@PathVariable UUID jobId) {
        return importJobService.getJob(jobId);
    }

    private boolean isMarkdownUpload(String fileName, String contentType) {
        if (fileName.endsWith(".md") || fileName.endsWith(".markdown")) {
            return true;
        }
        // Guard against .pdf files mislabeled with a Markdown content type.
        return !fileName.endsWith(".pdf")
                && ("text/markdown".equals(contentType) || "text/x-markdown".equals(contentType));
    }

    private boolean isPdfUpload(String fileName, String contentType, byte[] bytes) {
        if (fileName.endsWith(".pdf") || "application/pdf".equals(contentType)) {
            return true;
        }
        // Fall back to %PDF- magic bytes only when the upload has no filename.
        return fileName.isEmpty() && startsWithPdfHeader(bytes);
    }

    private boolean startsWithPdfHeader(byte[] bytes) {
        return bytes.length >= 5
                && bytes[0] == '%'
                && bytes[1] == 'P'
                && bytes[2] == 'D'
                && bytes[3] == 'F'
                && bytes[4] == '-';
    }

    private String baseContentType(String rawContentType) {
        if (rawContentType == null) {
            return "";
        }
        int semicolon = rawContentType.indexOf(';');
        String base = semicolon >= 0 ? rawContentType.substring(0, semicolon) : rawContentType;
        return base.strip().toLowerCase(Locale.ROOT);
    }

    private String decodeUtf8Strict(byte[] bytes) {
        try {
            // Reject invalid UTF-8 sequences instead of silently inserting replacement characters.
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Uploaded Markdown file must be valid UTF-8 text", e);
        }
    }

    /**
     * Lists imported rulebooks, optionally filtered by game system.
     *
     * @param gameSystem optional game system filter (case-insensitive); returns all rulebooks when omitted or blank
     * @return list of matching rulebook summaries
     */
    @GetMapping
    public List<RulebookSummary> listRulebooks(
            @RequestParam(value = "gameSystem", required = false) String gameSystem
    ) {
        return rulebookService.listRulebooks(gameSystem);
    }

    /**
     * Searches rulebook chunks using keyword, semantic, or hybrid retrieval.
     *
     * @param rulebookId optional rulebook ID to scope the search; searches all rulebooks when omitted
     * @param query      search keywords, phrase, or question; must not be blank
     * @param page       optional 0-based page index (defaults to {@code 0})
     * @param maxResults optional maximum hits per page (defaults to 10, clamped to 25)
     * @param mode       retrieval mode (defaults to {@link SearchMode#HYBRID})
     * @return paginated search results containing matching chunks and scores
     * @throws IllegalArgumentException if {@code query} is blank
     * @throws IllegalStateException    if {@link SearchMode#SEMANTIC} is requested while embeddings are disabled
     */
    @GetMapping("/search")
    public RuleSearchResponse searchRules(
            @RequestParam(value = "rulebookId", required = false) Long rulebookId,
            @RequestParam("query") @NotBlank String query,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "maxResults", required = false) Integer maxResults,
            @RequestParam(value = "mode", defaultValue = "HYBRID") SearchMode mode
    ) {
        return rulebookService.searchRules(rulebookId, query, page, maxResults, mode);
    }

    /**
     * Recomputes and stores vector embeddings for all chunks of a single rulebook.
     *
     * @param rulebookId identifier of the rulebook to re-embed
     * @return re-embedding result containing the model identifier and embedded chunk count
     * @throws RulebookNotFoundException if no rulebook exists with {@code rulebookId}
     * @throws IllegalStateException     if the embedding model is disabled
     */
    @PostMapping("/{rulebookId}/re-embed")
    public ReembedResult reembedRulebook(@PathVariable Long rulebookId) {
        return rulebookService.reembedRulebook(rulebookId);
    }

    /**
     * Recomputes and stores vector embeddings for every imported rulebook.
     *
     * @return list of per-rulebook re-embedding results
     * @throws IllegalStateException if the embedding model is disabled
     */
    @PostMapping("/re-embed")
    public List<ReembedResult> reembedAllRulebooks() {
        return rulebookService.reembedAllRulebooks();
    }

    /**
     * Updates the PostgreSQL FTS language of an existing rulebook and re-indexes its chunks.
     *
     * @param rulebookId identifier of the rulebook to update
     * @param language   PostgreSQL FTS language name, ISO 639-1 code, or BCP-47 tag
     * @return updated summary of the rulebook
     * @throws RulebookNotFoundException if no rulebook exists with {@code rulebookId}
     * @throws IllegalArgumentException  if {@code language} is blank or unsupported
     */
    @PatchMapping("/{rulebookId}/language")
    public RulebookSummary updateLanguage(
            @PathVariable Long rulebookId,
            @RequestParam("language") @NotBlank String language
    ) {
        return rulebookService.updateRulebookLanguage(rulebookId, language);
    }

    /**
     * Returns the stored Markdown content of a rulebook, inline or as a file download.
     *
     * @param rulebookId identifier of the rulebook
     * @param download   {@code true} to return a {@code Content-Disposition: attachment} header; {@code false} for inline
     * @return UTF-8 Markdown response with appropriate content-type and optional attachment headers
     * @throws RulebookNotFoundException if no rulebook exists with {@code rulebookId}
     */
    @GetMapping("/{rulebookId}/markdown")
    public ResponseEntity<String> getMarkdown(
            @PathVariable Long rulebookId,
            @RequestParam(value = "download", defaultValue = "false") boolean download
    ) {
        RulebookMarkdownResponse markdown = rulebookService.getMarkdown(rulebookId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(TEXT_MARKDOWN_UTF8);
        // Set Content-Disposition only when download=true and a stored filename is available.
        if (download && markdown.fileName() != null) {
            headers.setContentDisposition(
                    ContentDisposition.attachment()
                            .filename(markdown.fileName(), StandardCharsets.UTF_8)
                            .build()
            );
        }
        return new ResponseEntity<>(markdown.content(), headers, HttpStatus.OK);
    }

    /**
     * Returns a filtered and bounded hierarchical table of contents for a rulebook.
     *
     * @param rulebookId identifier of the rulebook
     * @param query      optional case-insensitive substring filter matched against section title and path
     * @param maxDepth   optional maximum heading depth (inclusive)
     * @param limit      optional maximum number of entries to return (default 100, max 500)
     * @param offset     optional 0-based start offset into the matching entries (default 0)
     * @return table of contents listing match totals, truncation flag, sections, and optional page ranges
     * @throws RulebookNotFoundException if no rulebook exists with {@code rulebookId}
     */
    @GetMapping("/{rulebookId}/toc")
    public RulebookTocResponse getToc(
            @PathVariable Long rulebookId,
            @RequestParam(value = "query", required = false) String query,
            @RequestParam(value = "maxDepth", required = false) Integer maxDepth,
            @RequestParam(value = "limit", required = false) Integer limit,
            @RequestParam(value = "offset", required = false) Integer offset
    ) {
        return rulebookService.getToc(rulebookId, query, maxDepth, limit, offset);
    }

    /**
     * Returns a size-bounded page of a rulebook section's Markdown content, optionally including nested subsections.
     *
     * @param rulebookId         identifier of the rulebook
     * @param sectionId          identifier of the section within {@code rulebookId}
     * @param includeSubsections {@code true} to include child subsections; {@code false} for only the target section
     * @param maxChars           optional soft character cap per response (default 12000, max 50000)
     * @param offsetChunks       optional 0-based chunk offset for pagination (default 0)
     * @return assembled section Markdown content, page range metadata, and pagination state
     * @throws RulebookNotFoundException        if no rulebook exists with {@code rulebookId}
     * @throws RulebookSectionNotFoundException if {@code sectionId} does not exist within {@code rulebookId}
     */
    @GetMapping("/{rulebookId}/sections/{sectionId}")
    public RuleSectionResponse getSection(
            @PathVariable Long rulebookId,
            @PathVariable Long sectionId,
            @RequestParam(value = "includeSubsections", defaultValue = "true") boolean includeSubsections,
            @RequestParam(value = "maxChars", required = false) Integer maxChars,
            @RequestParam(value = "offsetChunks", required = false) Integer offsetChunks
    ) {
        return rulebookService.getSection(rulebookId, sectionId, includeSubsections, maxChars, offsetChunks);
    }

    /**
     * Returns a single rule chunk along with optional neighboring context chunks.
     *
     * @param rulebookId identifier of the rulebook
     * @param chunkId    identifier of the target chunk
     * @param context    optional number of neighboring chunks before and after (clamped to 0–3; defaults to 0)
     * @return target chunk details and surrounding context chunks
     * @throws RulebookNotFoundException  if no rulebook exists with {@code rulebookId}
     * @throws RuleChunkNotFoundException if {@code chunkId} does not exist within {@code rulebookId}
     */
    @GetMapping("/{rulebookId}/chunks/{chunkId}")
    public RuleChunkResponse getChunk(
            @PathVariable Long rulebookId,
            @PathVariable Long chunkId,
            @RequestParam(value = "context", required = false) Integer context
    ) {
        return rulebookService.getChunk(rulebookId, chunkId, context);
    }

    /**
     * Deletes a rulebook, its indexed sections and chunks, and its stored Markdown file.
     *
     * @param rulebookId identifier of the rulebook to delete
     * @throws RulebookNotFoundException if no rulebook exists with {@code rulebookId}
     */
    @DeleteMapping("/{rulebookId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRulebook(@PathVariable Long rulebookId) {
        rulebookService.deleteRulebook(rulebookId);
    }

    /**
     * Maps {@link ImportJobNotFoundException} to an HTTP 404 {@link ProblemDetail} response.
     *
     * @param ex missing-import-job exception
     * @return 404 Not Found problem detail
     */
    @ExceptionHandler(ImportJobNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleImportJobNotFound(ImportJobNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    /**
     * Maps {@link RulebookNotFoundException} to an HTTP 404 {@link ProblemDetail} response.
     *
     * @param ex missing-rulebook exception
     * @return 404 Not Found problem detail
     */
    @ExceptionHandler(RulebookNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleRulebookNotFound(RulebookNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    /**
     * Maps {@link RulebookSectionNotFoundException} to an HTTP 404 {@link ProblemDetail} response.
     *
     * @param ex missing-section exception
     * @return 404 Not Found problem detail
     */
    @ExceptionHandler(RulebookSectionNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleSectionNotFound(RulebookSectionNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    /**
     * Maps {@link RuleChunkNotFoundException} to an HTTP 404 {@link ProblemDetail} response.
     *
     * @param ex missing-chunk exception
     * @return 404 Not Found problem detail
     */
    @ExceptionHandler(RuleChunkNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleChunkNotFound(RuleChunkNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    /**
     * Maps {@link InvalidPdfException} to an HTTP 400 {@link ProblemDetail} response.
     *
     * @param ex invalid-PDF exception
     * @return 400 Bad Request problem detail
     */
    @ExceptionHandler(InvalidPdfException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleInvalidPdf(InvalidPdfException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    /**
     * Maps {@link IllegalArgumentException} to an HTTP 400 {@link ProblemDetail} response.
     *
     * @param ex invalid-argument exception
     * @return 400 Bad Request problem detail
     */
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    /**
     * Maps {@link IllegalStateException} (such as semantic search or re-embedding when embeddings are disabled)
     * to an HTTP 400 {@link ProblemDetail} response.
     *
     * @param ex invalid-state exception
     * @return 400 Bad Request problem detail
     */
    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleIllegalState(IllegalStateException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    /**
     * Maps Bean Validation {@link ConstraintViolationException} failures to an HTTP 400
     * {@link ProblemDetail} response summarizing each violated parameter.
     *
     * @param ex constraint violation exception raised during parameter validation
     * @return 400 Bad Request problem detail listing violated constraints
     */
    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleConstraintViolation(ConstraintViolationException ex) {
        // Format individual violations as "propertyPath: message" for clear client feedback.
        String detail = ex.getConstraintViolations().stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .collect(Collectors.joining("; "));
        // Fall back to the exception message when no individual violations are present.
        if (detail.isBlank()) {
            detail = ex.getMessage();
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
    }
}
