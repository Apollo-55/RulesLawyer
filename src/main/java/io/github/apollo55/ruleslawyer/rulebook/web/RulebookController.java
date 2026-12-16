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

@RestController
@RequestMapping("/api/rulebooks")
@Validated
public class RulebookController {

    private static final MediaType TEXT_MARKDOWN_UTF8 = MediaType.parseMediaType("text/markdown;charset=UTF-8");

    private final RulebookService rulebookService;

    public RulebookController(RulebookService rulebookService) {
        this.rulebookService = rulebookService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public RulebookSummary uploadRulebook(
            @RequestParam("file") MultipartFile file,
            @RequestParam("title") @NotBlank String title,
            @RequestParam("gameSystem") @NotBlank String gameSystem
    ) {
        try {
            byte[] bytes = file.getBytes();
            String fileName = file.getOriginalFilename() == null
                    ? ""
                    : file.getOriginalFilename().strip().toLowerCase(Locale.ROOT);
            String contentType = baseContentType(file.getContentType());

            if (isMarkdownUpload(fileName, contentType)) {
                String markdown = decodeUtf8Strict(bytes);
                return rulebookService.importMarkdownRulebook(title, gameSystem, markdown);
            }
            if (isPdfUpload(fileName, contentType, bytes)) {
                return rulebookService.importRulebook(title, gameSystem, bytes);
            }
            throw new IllegalArgumentException("Unsupported file type: upload a PDF (.pdf) or Markdown (.md) file");
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read uploaded file", e);
        }
    }

    @PostMapping(consumes = {"text/markdown", "text/x-markdown"})
    @ResponseStatus(HttpStatus.CREATED)
    public RulebookSummary uploadMarkdownRulebook(
            @RequestParam("title") @NotBlank String title,
            @RequestParam("gameSystem") @NotBlank String gameSystem,
            @RequestBody String markdown
    ) {
        return rulebookService.importMarkdownRulebook(title, gameSystem, markdown);
    }

    private boolean isMarkdownUpload(String fileName, String contentType) {
        if (fileName.endsWith(".md") || fileName.endsWith(".markdown")) {
            return true;
        }
        return !fileName.endsWith(".pdf")
                && ("text/markdown".equals(contentType) || "text/x-markdown".equals(contentType));
    }

    private boolean isPdfUpload(String fileName, String contentType, byte[] bytes) {
        if (fileName.endsWith(".pdf") || "application/pdf".equals(contentType)) {
            return true;
        }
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
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException("Uploaded Markdown file must be valid UTF-8 text", e);
        }
    }

    @GetMapping
    public List<RulebookSummary> listRulebooks(
            @RequestParam(value = "gameSystem", required = false) String gameSystem
    ) {
        return rulebookService.listRulebooks(gameSystem);
    }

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

    @PostMapping("/{rulebookId}/re-embed")
    public ReembedResult reembedRulebook(@PathVariable Long rulebookId) {
        return rulebookService.reembedRulebook(rulebookId);
    }

    @PostMapping("/re-embed")
    public List<ReembedResult> reembedAllRulebooks() {
        return rulebookService.reembedAllRulebooks();
    }

    @GetMapping("/{rulebookId}/markdown")
    public ResponseEntity<String> getMarkdown(
            @PathVariable Long rulebookId,
            @RequestParam(value = "download", defaultValue = "false") boolean download
    ) {
        RulebookMarkdownResponse markdown = rulebookService.getMarkdown(rulebookId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(TEXT_MARKDOWN_UTF8);
        if (download && markdown.fileName() != null) {
            headers.setContentDisposition(
                    ContentDisposition.attachment()
                            .filename(markdown.fileName(), StandardCharsets.UTF_8)
                            .build()
            );
        }
        return new ResponseEntity<>(markdown.content(), headers, HttpStatus.OK);
    }

    @GetMapping("/{rulebookId}/toc")
    public RulebookTocResponse getToc(@PathVariable Long rulebookId) {
        return rulebookService.getToc(rulebookId);
    }

    @GetMapping("/{rulebookId}/sections/{sectionId}")
    public RuleSectionResponse getSection(
            @PathVariable Long rulebookId,
            @PathVariable Long sectionId,
            @RequestParam(value = "includeSubsections", defaultValue = "true") boolean includeSubsections
    ) {
        return rulebookService.getSection(rulebookId, sectionId, includeSubsections);
    }

    @GetMapping("/{rulebookId}/chunks/{chunkId}")
    public RuleChunkResponse getChunk(
            @PathVariable Long rulebookId,
            @PathVariable Long chunkId,
            @RequestParam(value = "context", required = false) Integer context
    ) {
        return rulebookService.getChunk(rulebookId, chunkId, context);
    }

    @DeleteMapping("/{rulebookId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteRulebook(@PathVariable Long rulebookId) {
        rulebookService.deleteRulebook(rulebookId);
    }

    @ExceptionHandler(RulebookNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleRulebookNotFound(RulebookNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(RulebookSectionNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleSectionNotFound(RulebookSectionNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(RuleChunkNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ProblemDetail handleChunkNotFound(RuleChunkNotFoundException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(InvalidPdfException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleInvalidPdf(InvalidPdfException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleIllegalArgument(IllegalArgumentException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleIllegalState(IllegalStateException ex) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ProblemDetail handleConstraintViolation(ConstraintViolationException ex) {
        String detail = ex.getConstraintViolations().stream()
                .map(violation -> violation.getPropertyPath() + ": " + violation.getMessage())
                .collect(Collectors.joining("; "));
        if (detail.isBlank()) {
            detail = ex.getMessage();
        }
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
    }
}
