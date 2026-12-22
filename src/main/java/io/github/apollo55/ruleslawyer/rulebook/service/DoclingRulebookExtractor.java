package io.github.apollo55.ruleslawyer.rulebook.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@link RulebookExtractor} implementation that delegates PDF-to-Markdown conversion to an
 * external Docling-Serve instance using its async task API ({@code POST /v1/convert/file/async},
 * {@code GET /v1/status/poll/{task_id}}, {@code GET /v1/result/{task_id}}), optionally falling back
 * to {@link OpenDataLoaderPdfExtractor} when Docling-Serve is unavailable or fails.
 */
@Service
public class DoclingRulebookExtractor implements RulebookExtractor {

    private static final Logger log = LoggerFactory.getLogger(DoclingRulebookExtractor.class);
    private static final String ASYNC_CONVERT_ENDPOINT = "/v1/convert/file/async";
    private static final String STATUS_POLL_TEMPLATE = "/v1/status/poll/{taskId}?wait={wait}";
    private static final String RESULT_TEMPLATE = "/v1/result/{taskId}";

    private static final int MAX_HTTP_CONNECT_TIMEOUT_SECONDS = 30;
    private static final int MAX_HTTP_READ_TIMEOUT_SECONDS = 60;
    private static final int POLL_WAIT_SECONDS = 5;
    private static final long MIN_POLL_INTERVAL_MS = 200L;

    private static final Pattern ATX_HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$");
    private static final String SUCCESS_STATUS = "success";
    private static final String PARTIAL_SUCCESS_STATUS = "partial_success";
    private static final String FAILURE_STATUS = "failure";
    private static final Set<String> TERMINAL_STATUSES = Set.of(
            SUCCESS_STATUS,
            PARTIAL_SUCCESS_STATUS,
            FAILURE_STATUS,
            "revoked",
            "cancelled",
            "error"
    );

    private final PdfExtractorProperties properties;
    private final OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor;
    private final RestClient restClient;

    /**
     * Creates a Docling extractor backed by a {@link RestClient} with bounded per-request HTTP
     * connect/read timeouts; overall conversion wait time is enforced by the polling deadline
     * configured via {@link PdfExtractorProperties#getDoclingTimeoutSeconds()}.
     *
     * @param properties                 PDF extraction configuration properties
     * @param openDataLoaderPdfExtractor fallback extractor used when configured
     */
    public DoclingRulebookExtractor(
            PdfExtractorProperties properties,
            OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor) {
        this.properties = properties;
        this.openDataLoaderPdfExtractor = openDataLoaderPdfExtractor;
        int totalTimeoutSec = Math.max(1, properties.getDoclingTimeoutSeconds());
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(Math.min(MAX_HTTP_CONNECT_TIMEOUT_SECONDS, totalTimeoutSec)));
        requestFactory.setReadTimeout(Duration.ofSeconds(Math.min(MAX_HTTP_READ_TIMEOUT_SECONDS, Math.max(10, totalTimeoutSec))));
        this.restClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Validates the supplied PDF bytes and converts them via Docling-Serve using default options.
     *
     * @param pdfBytes raw PDF document bytes
     * @return extracted document containing the total page count and Markdown with page markers
     * @throws InvalidPdfException if the PDF is invalid or Docling fails with fallback disabled
     */
    @Override
    public ExtractedDocument extract(byte[] pdfBytes) {
        return extract(pdfBytes, ExtractionOptions.defaults());
    }

    /**
     * Validates the supplied PDF bytes and converts them via Docling-Serve's async task API,
     * converting Docling page break placeholders into sequential {@code <!-- page: N -->} markers.
     *
     * <p>Uses {@code /v1/convert/file/async} instead of the synchronous endpoint so large PDFs do
     * not trip Docling-Serve's {@code DOCLING_SERVE_MAX_SYNC_WAIT=120} limit.
     *
     * <p>When Docling-Serve fails and {@link PdfExtractorProperties#isDoclingFallbackToOpenDataLoader()}
     * is {@code true}, delegates to {@link OpenDataLoaderPdfExtractor#extract(byte[], ExtractionOptions)}.
     *
     * @param pdfBytes raw PDF document bytes
     * @param options  optional per-request overrides forwarded on OpenDataLoader fallback
     * @return extracted document containing the total page count and Markdown with page markers
     * @throws InvalidPdfException if the PDF is invalid or Docling fails with fallback disabled
     */
    @Override
    public ExtractedDocument extract(byte[] pdfBytes, ExtractionOptions options) {
        int totalPages = OpenDataLoaderPdfExtractor.validatePdfAndCountPages(pdfBytes);
        String baseUrl = normalizeBaseUrl(properties.getDoclingUrl());
        String placeholder = properties.getDoclingPageBreakPlaceholder();
        int timeoutSeconds = Math.max(1, properties.getDoclingTimeoutSeconds());
        Instant deadline = Instant.now().plusSeconds(timeoutSeconds);

        try {
            String taskId = submitAsyncTask(baseUrl, pdfBytes, placeholder, totalPages);
            pollUntilTerminal(baseUrl, taskId, deadline, timeoutSeconds);
            String markdown = fetchResultMarkdown(baseUrl, taskId, placeholder);
            return new ExtractedDocument(totalPages, markdown);
        } catch (RestClientException | IllegalStateException e) {
            if (properties.isDoclingFallbackToOpenDataLoader()) {
                log.warn("Docling-Serve extraction failed ({}); falling back to OpenDataLoader", e.getMessage(), e);
                return openDataLoaderPdfExtractor.extract(pdfBytes, options);
            }
            throw new InvalidPdfException("Failed to process PDF document with Docling-Serve: " + e.getMessage(), e);
        }
    }

    private String submitAsyncTask(String baseUrl, byte[] pdfBytes, String placeholder, int totalPages) {
        String endpoint = baseUrl + ASYNC_CONVERT_ENDPOINT;
        MultiValueMap<String, Object> multipart = buildMultipartBody(pdfBytes, placeholder);
        DoclingTaskStatusResponse response = restClient.post()
                .uri(endpoint)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .accept(MediaType.APPLICATION_JSON)
                .body(multipart)
                .retrieve()
                .body(DoclingTaskStatusResponse.class);

        if (response == null || response.task_id() == null || response.task_id().isBlank()) {
            throw new IllegalStateException("Docling-Serve async submit response did not include task_id");
        }
        String taskId = response.task_id().trim();
        log.info("Submitted Docling-Serve async task {} for PDF ({} pages) [url={}, doOcr={}]",
                taskId, totalPages, endpoint, properties.isDoclingDoOcr());
        return taskId;
    }

    private void pollUntilTerminal(String baseUrl, String taskId, Instant deadline, int timeoutSeconds) {
        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                throw new IllegalStateException("Docling-Serve extraction interrupted");
            }
            long remainingMillis = Duration.between(Instant.now(), deadline).toMillis();
            if (remainingMillis <= 0) {
                throw new IllegalStateException(
                        "Docling-Serve async task " + taskId + " timed out after " + timeoutSeconds + "s");
            }

            int waitSeconds = remainingMillis < 1000L
                    ? 0
                    : (int) Math.min(POLL_WAIT_SECONDS, remainingMillis / 1000L);
            long pollStartMs = System.currentTimeMillis();

            DoclingTaskStatusResponse statusResponse = restClient.get()
                    .uri(baseUrl + STATUS_POLL_TEMPLATE, taskId, waitSeconds)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(DoclingTaskStatusResponse.class);

            if (statusResponse == null || statusResponse.task_status() == null || statusResponse.task_status().isBlank()) {
                throw new IllegalStateException(
                        "Docling-Serve status poll for task " + taskId + " returned no task_status");
            }

            String status = statusResponse.task_status().trim().toLowerCase(Locale.ROOT);
            if (TERMINAL_STATUSES.contains(status)) {
                if (SUCCESS_STATUS.equals(status) || PARTIAL_SUCCESS_STATUS.equals(status)) {
                    log.info("Docling-Serve async task {} finished with status {}", taskId, status);
                    return;
                }
                String errorDetail = statusResponse.error_message() != null && !statusResponse.error_message().isBlank()
                        ? statusResponse.error_message()
                        : "no error message";
                throw new IllegalStateException(
                        "Docling-Serve async task " + taskId + " failed (status=" + status + ", error=" + errorDetail + ")");
            }

            long elapsedMs = System.currentTimeMillis() - pollStartMs;
            if (elapsedMs < MIN_POLL_INTERVAL_MS) {
                long remainingAfterPoll = Duration.between(Instant.now(), deadline).toMillis();
                long sleepMs = Math.min(MIN_POLL_INTERVAL_MS - elapsedMs, remainingAfterPoll);
                if (sleepMs > 0) {
                    try {
                        Thread.sleep(sleepMs);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("Docling-Serve extraction interrupted", ie);
                    }
                }
            }
        }
    }

    private String fetchResultMarkdown(String baseUrl, String taskId, String placeholder) {
        DoclingConvertResponse response = restClient.get()
                .uri(baseUrl + RESULT_TEMPLATE, taskId)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .body(DoclingConvertResponse.class);

        if (response == null) {
            throw new IllegalStateException("Docling-Serve returned an empty result for task " + taskId);
        }
        if (FAILURE_STATUS.equalsIgnoreCase(response.status())) {
            throw new IllegalStateException("Docling-Serve reported conversion failure for task " + taskId);
        }
        if (response.document() == null || response.document().md_content() == null) {
            throw new IllegalStateException("Docling-Serve response did not include document.md_content");
        }
        String sanitized = sanitizeDoclingMarkdown(response.document().md_content());
        return insertPageMarkers(sanitized, placeholder);
    }

    /**
     * Cleans Docling-Serve Markdown artifacts outside fenced code blocks: replaces literal
     * {@code \t} escape sequences and real tab characters with spaces, strips trailing horizontal
     * whitespace, and collapses repeated spaces in ATX headings.
     */
    static String sanitizeDoclingMarkdown(String mdContent) {
        if (mdContent == null || mdContent.isEmpty()) {
            return mdContent == null ? "" : mdContent;
        }
        String[] lines = mdContent.split("\\R", -1);
        StringBuilder result = new StringBuilder(mdContent.length());
        String activeFence = null;

        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                result.append('\n');
            }
            String line = lines[i];
            String trimmed = line.strip();

            if (activeFence != null) {
                if (trimmed.startsWith(activeFence) && trimmed.substring(activeFence.length()).isBlank()) {
                    activeFence = null;
                }
                result.append(line);
                continue;
            }

            if (trimmed.startsWith("```")) {
                activeFence = "```";
                result.append(line);
                continue;
            }
            if (trimmed.startsWith("~~~")) {
                activeFence = "~~~";
                result.append(line);
                continue;
            }

            String cleaned = line.replace("\\t", " ")
                    .replace('\t', ' ')
                    .replaceAll("[ \\t]+$", "");
            String cleanedTrimmed = cleaned.stripLeading();
            Matcher headingMatcher = ATX_HEADING.matcher(cleanedTrimmed);
            if (headingMatcher.matches()) {
                String collapsedTitle = headingMatcher.group(2).strip().replaceAll(" {2,}", " ");
                cleaned = headingMatcher.group(1) + (collapsedTitle.isEmpty() ? "" : " " + collapsedTitle);
            }
            result.append(cleaned);
        }
        return result.toString();
    }

    private MultiValueMap<String, Object> buildMultipartBody(byte[] pdfBytes, String placeholder) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        ByteArrayResource pdfResource = new ByteArrayResource(pdfBytes) {
            @Override
            public String getFilename() {
                return "input.pdf";
            }
        };
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.APPLICATION_PDF);
        body.add("files", new HttpEntity<>(pdfResource, fileHeaders));
        body.add("to_formats", "md");
        body.add("do_ocr", String.valueOf(properties.isDoclingDoOcr()));
        body.add("md_page_break_placeholder", placeholder != null ? placeholder : "");
        return body;
    }

    private static String normalizeBaseUrl(String baseUrl) {
        String trimmed = baseUrl == null ? "" : baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String insertPageMarkers(String mdContent, String placeholder) {
        StringBuilder result = new StringBuilder(mdContent.length() + 64);
        int pageNumber = 1;
        result.append(pageMarker(pageNumber));

        if (placeholder == null || placeholder.isEmpty()) {
            result.append(mdContent);
            return result.toString();
        }

        int cursor = 0;
        int matchIndex;
        while ((matchIndex = mdContent.indexOf(placeholder, cursor)) >= 0) {
            result.append(mdContent, cursor, matchIndex);
            pageNumber++;
            result.append(pageMarker(pageNumber));
            cursor = matchIndex + placeholder.length();
        }
        result.append(mdContent, cursor, mdContent.length());
        return result.toString();
    }

    private static String pageMarker(int pageNumber) {
        return OpenDataLoaderPdfExtractor.PAGE_MARKER_TEMPLATE
                .replace("%page-number%", String.valueOf(pageNumber));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DoclingTaskStatusResponse(String task_id, String task_status, String error_message) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DoclingConvertResponse(String status, DoclingDocument document) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record DoclingDocument(String md_content) {}
}
