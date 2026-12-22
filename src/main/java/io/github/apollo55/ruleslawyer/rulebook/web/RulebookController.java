package io.github.apollo55.ruleslawyer.rulebook.web;

import io.github.apollo55.ruleslawyer.rulebook.dto.ReembedResult;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSectionResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookMarkdownResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookTocResponse;
import io.github.apollo55.ruleslawyer.rulebook.service.InvalidPdfException;
import io.github.apollo55.ruleslawyer.rulebook.service.RuleChunkNotFoundException;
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
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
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

    /**
     * Creates a controller delegating rulebook operations to {@link RulebookService}.
     *
     * @param rulebookService service backing rulebook ingestion, search, and retrieval
     */
    public RulebookController(RulebookService rulebookService) {
        this.rulebookService = rulebookService;
    }

    /**
     * Imports a rulebook from a multipart PDF ({@code .pdf}) or UTF-8 Markdown
     * ({@code .md}, {@code .markdown}) upload.
     *
     * @param file       uploaded rulebook file
     * @param title      human-readable title for the rulebook; must not be blank
     * @param gameSystem tabletop RPG system name (e.g. {@code "D&D 5e"}); must not be blank
     * @param language   optional FTS language (e.g. {@code "german"}, {@code "de"}, {@code "english"}, {@code "simple"})
     * @return summary of the imported rulebook
     * @throws IllegalArgumentException if the file format is unsupported, {@code language} is invalid, or a Markdown upload is not valid UTF-8
     * @throws UncheckedIOException     if reading bytes from {@code file} fails
     * @throws InvalidPdfException      if an uploaded PDF is malformed or has no pages
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public RulebookSummary uploadRulebook(
            @RequestParam("file") MultipartFile file,
            @RequestParam("title") @NotBlank String title,
            @RequestParam("gameSystem") @NotBlank String gameSystem,
            @RequestParam(value = "language", required = false) String language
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
                return rulebookService.importMarkdownRulebook(title, gameSystem, markdown, language);
            }
            if (isPdfUpload(fileName, contentType, bytes)) {
                return rulebookService.importRulebook(title, gameSystem, bytes, language);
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
     * @param markdown   raw Markdown document content
     * @return summary of the imported rulebook
     * @throws IllegalArgumentException if {@code title}, {@code gameSystem}, {@code language}, or {@code markdown} is invalid
     */
    @PostMapping(consumes = {"text/markdown", "text/x-markdown"})
    @ResponseStatus(HttpStatus.CREATED)
    public RulebookSummary uploadMarkdownRulebook(
            @RequestParam("title") @NotBlank String title,
            @RequestParam("gameSystem") @NotBlank String gameSystem,
            @RequestParam(value = "language", required = false) String language,
            @RequestBody String markdown
    ) {
        return rulebookService.importMarkdownRulebook(title, gameSystem, markdown, language);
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
     * Returns the hierarchical table of contents for a rulebook.
     *
     * @param rulebookId identifier of the rulebook
     * @return table of contents listing sections and optional page ranges
     * @throws RulebookNotFoundException if no rulebook exists with {@code rulebookId}
     */
    @GetMapping("/{rulebookId}/toc")
    public RulebookTocResponse getToc(@PathVariable Long rulebookId) {
        return rulebookService.getToc(rulebookId);
    }

    /**
     * Returns the Markdown content of a rulebook section, optionally including nested subsections.
     *
     * @param rulebookId         identifier of the rulebook
     * @param sectionId          identifier of the section within {@code rulebookId}
     * @param includeSubsections {@code true} to include child subsections; {@code false} for only the target section
     * @return assembled section Markdown content and page range metadata
     * @throws RulebookNotFoundException        if no rulebook exists with {@code rulebookId}
     * @throws RulebookSectionNotFoundException if {@code sectionId} does not exist within {@code rulebookId}
     */
    @GetMapping("/{rulebookId}/sections/{sectionId}")
    public RuleSectionResponse getSection(
            @PathVariable Long rulebookId,
            @PathVariable Long sectionId,
            @RequestParam(value = "includeSubsections", defaultValue = "true") boolean includeSubsections
    ) {
        return rulebookService.getSection(rulebookId, sectionId, includeSubsections);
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
