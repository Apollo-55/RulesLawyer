package io.github.apollo55.ruleslawyer.rulebook.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Base class for managed cloud PDF-to-Markdown {@link NamedRulebookExtractor} implementations.
 *
 * <p>Handles fail-fast configuration validation, PDF header/page-count checks, optional
 * PDF splitting for provider size/page limits, retry/backoff execution, Markdown sanitization,
 * sequential {@code <!-- page: N -->} marker assembly, secret redaction, and optional fallback
 * to {@link OpenDataLoaderPdfExtractor}.
 *
 * <p>To add a new cloud provider, extend this class as a {@code @Service}, implement the
 * provider-specific chunk call, and bind its configuration properties.
 */
public abstract class AbstractCloudRulebookExtractor implements NamedRulebookExtractor {

    private static final int MAX_HTTP_CONNECT_TIMEOUT_SECONDS = 30;
    private static final int MAX_HTTP_READ_TIMEOUT_SECONDS = 180;

    private final Logger log = LoggerFactory.getLogger(getClass());
    private final PdfExtractorProperties properties;
    private final OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor;
    private final CloudApiRetrySupport.Sleeper sleeper;

    /**
     * Creates a cloud extractor using standard thread sleeping between retries.
     *
     * @param properties                 shared PDF extraction configuration properties
     * @param openDataLoaderPdfExtractor fallback extractor used when explicitly enabled
     */
    protected AbstractCloudRulebookExtractor(
            PdfExtractorProperties properties,
            OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor
    ) {
        this(properties, openDataLoaderPdfExtractor, Thread::sleep);
    }

    /**
     * Creates a cloud extractor with a custom retry sleeper (intended for fast unit tests).
     *
     * @param properties                 shared PDF extraction configuration properties
     * @param openDataLoaderPdfExtractor fallback extractor used when explicitly enabled
     * @param sleeper                    sleep hook invoked between retry attempts
     */
    AbstractCloudRulebookExtractor(
            PdfExtractorProperties properties,
            OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor,
            CloudApiRetrySupport.Sleeper sleeper
    ) {
        this.properties = properties;
        this.openDataLoaderPdfExtractor = openDataLoaderPdfExtractor;
        this.sleeper = sleeper != null ? sleeper : Thread::sleep;
    }

    /**
     * Returns the human-readable provider name used in logs and error messages.
     *
     * @return provider display name (e.g. {@code "Mistral OCR"})
     */
    protected abstract String providerDisplayName();

    /**
     * Returns the configured API key for this provider.
     *
     * @return API key string, or {@code null}/blank/{@code "disabled"} when unconfigured
     */
    protected abstract String apiKey();

    /**
     * Returns a user-facing hint naming the environment variable/property for the API key.
     *
     * @return configuration hint included in fail-fast validation errors
     */
    protected abstract String apiKeyEnvHint();

    /**
     * Returns the overall extraction timeout deadline in seconds.
     *
     * @return timeout in seconds
     */
    protected abstract int timeoutSeconds();

    /**
     * Returns the maximum byte size per PDF chunk sent to the provider ({@code <= 0} disables splitting by size).
     *
     * @return maximum chunk size in bytes
     */
    protected abstract long maxChunkBytes();

    /**
     * Returns the maximum number of pages per PDF chunk sent to the provider ({@code <= 0} disables splitting by pages).
     *
     * @return maximum pages per chunk
     */
    protected abstract int maxPagesPerChunk();

    /**
     * Returns whether runtime failures from the cloud API should fall back to {@link OpenDataLoaderPdfExtractor}.
     *
     * @return {@code true} to enable fallback; {@code false} to surface extraction errors explicitly
     */
    protected abstract boolean fallbackToOpenDataLoader();

    /**
     * Extracts per-page Markdown for a single PDF chunk using the provider's API.
     *
     * @param chunk    contiguous slice of the source PDF (with 1-based {@code startPageOneBased})
     * @param options  per-request extraction options
     * @param deadline overall timeout deadline for the entire extraction
     * @return ordered or unordered list of {@link MarkdownExtractorSupport.PageMarkdown} entries for this chunk
     */
    protected abstract List<MarkdownExtractorSupport.PageMarkdown> extractChunk(
            PdfChunkSplitter.PdfChunk chunk,
            ExtractionOptions options,
            Instant deadline
    );

    /**
     * Whether to strip non-HTTP local image placeholder links (e.g. {@code ![img-0.jpeg](img-0.jpeg)})
     * during final Markdown sanitization.
     *
     * @return {@code true} by default
     */
    protected boolean stripLocalImageLinks() {
        return true;
    }

    /**
     * Provides access to the shared {@link PdfExtractorProperties}.
     *
     * @return PDF extraction configuration properties
     */
    protected PdfExtractorProperties properties() {
        return properties;
    }

    /**
     * Builds a {@link RestClient} with bounded connect and read timeouts.
     *
     * @param connectTimeoutSec desired connect timeout in seconds (clamped to {@code 1..30})
     * @param readTimeoutSec    desired read timeout in seconds (clamped to {@code 1..180})
     * @return configured {@link RestClient}
     */
    protected RestClient createRestClient(int connectTimeoutSec, int readTimeoutSec) {
        int clampedConnect = Math.max(1, Math.min(MAX_HTTP_CONNECT_TIMEOUT_SECONDS, connectTimeoutSec));
        int clampedRead = Math.max(1, Math.min(MAX_HTTP_READ_TIMEOUT_SECONDS, readTimeoutSec));
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(clampedConnect));
        requestFactory.setReadTimeout(Duration.ofSeconds(clampedRead));
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    /**
     * Executes a provider REST operation with shared retry/backoff semantics and secret redaction.
     *
     * @param operation short label for the API step
     * @param deadline  overall timeout deadline
     * @param action    HTTP call supplier
     * @param <T>       return type
     * @return result of the successful API call
     */
    protected <T> T executeWithRetry(String operation, Instant deadline, Supplier<T> action) {
        return CloudApiRetrySupport.executeWithRetry(
                providerDisplayName(),
                operation,
                deadline,
                properties.getCloud(),
                sleeper,
                apiKey(),
                action
        );
    }

    /**
     * Verifies that the provider API key is configured and not set to {@code "disabled"}.
     *
     * @throws IllegalStateException if the API key is missing, blank, or {@code "disabled"}
     */
    @Override
    public void validateConfiguration() {
        String key = apiKey();
        if (key == null || key.isBlank() || "disabled".equalsIgnoreCase(key.trim())) {
            throw new IllegalStateException(
                    providerDisplayName() + " extractor is not configured: set " + apiKeyEnvHint()
            );
        }
    }

    @Override
    public ExtractedDocument extract(byte[] pdfBytes) {
        return extract(pdfBytes, ExtractionOptions.defaults());
    }

    @Override
    public ExtractedDocument extract(byte[] pdfBytes, ExtractionOptions options) {
        // Fail fast on missing API key before fallback handling so misconfiguration is never hidden.
        validateConfiguration();
        int totalPages = OpenDataLoaderPdfExtractor.validatePdfAndCountPages(pdfBytes);
        ExtractionOptions effectiveOptions = options != null ? options : ExtractionOptions.defaults();
        int timeoutSec = Math.max(1, timeoutSeconds());
        Instant deadline = Instant.now().plusSeconds(timeoutSec);

        try {
            List<PdfChunkSplitter.PdfChunk> chunks =
                    PdfChunkSplitter.splitIfNeeded(pdfBytes, totalPages, maxChunkBytes(), maxPagesPerChunk());
            log.info("Extracting PDF ({} pages, {} bytes) with {} in {} chunk(s)",
                    totalPages, pdfBytes.length, providerDisplayName(), chunks.size());

            List<MarkdownExtractorSupport.PageMarkdown> allPages = new ArrayList<>(totalPages);
            for (int i = 0; i < chunks.size(); i++) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new CloudApiRetrySupport.CloudExtractionException(
                            providerDisplayName() + " extraction interrupted"
                    );
                }
                if (Duration.between(Instant.now(), deadline).toMillis() <= 0) {
                    throw new CloudApiRetrySupport.CloudExtractionException(
                            providerDisplayName() + " extraction timed out after " + timeoutSec + "s"
                    );
                }
                PdfChunkSplitter.PdfChunk chunk = chunks.get(i);
                List<MarkdownExtractorSupport.PageMarkdown> chunkPages =
                        extractChunk(chunk, effectiveOptions, deadline);
                allPages.addAll(chunkPages);
            }

            String markdown = MarkdownExtractorSupport.assemblePagedMarkdown(allPages, stripLocalImageLinks());
            return new ExtractedDocument(totalPages, markdown);
        } catch (RestClientException | CloudApiRetrySupport.CloudExtractionException | IllegalStateException e) {
            String safeMessage = CloudApiRetrySupport.sanitizeMessage(e.getMessage(), apiKey());
            if (fallbackToOpenDataLoader()) {
                log.warn("{} extraction failed ({}); falling back to OpenDataLoader",
                        providerDisplayName(), safeMessage);
                return openDataLoaderPdfExtractor.extract(pdfBytes, effectiveOptions);
            }
            throw new InvalidPdfException(
                    "Failed to process PDF document with " + providerDisplayName() + ": " + safeMessage,
                    e
            );
        }
    }
}
