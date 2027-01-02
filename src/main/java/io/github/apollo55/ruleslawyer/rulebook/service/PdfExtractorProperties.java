package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;

/**
 * Configuration properties controlling PDF-to-Markdown extraction under {@code ruleslawyer.pdf}.
 */
@Component
@ConfigurationProperties("ruleslawyer.pdf")
public class PdfExtractorProperties {

    /** Extractor identifier for the embedded OpenDataLoader PDF engine. */
    public static final String EXTRACTOR_OPENDATALOADER = "opendataloader";

    /** Extractor identifier for an external Docling-Serve instance. */
    public static final String EXTRACTOR_DOCLING = "docling";

    /** Extractor identifier for the managed Mistral OCR cloud API. */
    public static final String EXTRACTOR_MISTRAL_OCR = "mistral-ocr";

    /** Reading order mode that applies XY-Cut layout reconstruction. */
    public static final String READING_ORDER_XYCUT = "xycut";

    /** Reading order mode that preserves the raw PDF content stream order. */
    public static final String READING_ORDER_OFF = "off";

    /** Active extractor backend ({@code opendataloader} or {@code docling}). */
    private String extractor = EXTRACTOR_OPENDATALOADER;

    /** Whether OpenDataLoader should use the PDF structure tree when present. */
    private boolean useStructTree = true;

    /** Reading order algorithm passed to OpenDataLoader ({@code xycut} or {@code off}). */
    private String readingOrder = READING_ORDER_XYCUT;

    /** Whether OpenDataLoader should include detected page headers and footers. */
    private boolean includeHeaderFooter = false;

    /** Worker thread count passed to OpenDataLoader. */
    private int threads = 1;

    /** Base URL of the Docling-Serve instance. */
    private String doclingUrl = "http://localhost:5001";

    /** Overall deadline in seconds for submitting and polling a Docling-Serve async conversion task. */
    private int doclingTimeoutSeconds = 3600;

    /** Whether Docling extraction failures should automatically fall back to OpenDataLoader. */
    private boolean doclingFallbackToOpenDataLoader = true;

    /** Whether Docling-Serve should run OCR on uploaded PDFs. */
    private boolean doclingDoOcr = false;

    /** Placeholder inserted between pages by Docling-Serve and rewritten to page markers. */
    private String doclingPageBreakPlaceholder = "<!-- ruleslawyer-page-break -->";

    /** Shared retry/backoff settings for managed cloud PDF extractor APIs. */
    private CloudRetry cloud = new CloudRetry();

    /** Configuration settings for the Mistral OCR cloud extractor. */
    private Mistral mistral = new Mistral();

    public String getExtractor() {
        return extractor;
    }

    public void setExtractor(String extractor) {
        this.extractor = extractor;
    }

    public boolean isUseStructTree() {
        return useStructTree;
    }

    public void setUseStructTree(boolean useStructTree) {
        this.useStructTree = useStructTree;
    }

    public String getReadingOrder() {
        return readingOrder;
    }

    public void setReadingOrder(String readingOrder) {
        this.readingOrder = readingOrder;
    }

    public boolean isIncludeHeaderFooter() {
        return includeHeaderFooter;
    }

    public void setIncludeHeaderFooter(boolean includeHeaderFooter) {
        this.includeHeaderFooter = includeHeaderFooter;
    }

    public int getThreads() {
        return threads;
    }

    public void setThreads(int threads) {
        this.threads = threads;
    }

    public String getDoclingUrl() {
        return doclingUrl;
    }

    public void setDoclingUrl(String doclingUrl) {
        this.doclingUrl = doclingUrl;
    }

    public int getDoclingTimeoutSeconds() {
        return doclingTimeoutSeconds;
    }

    public void setDoclingTimeoutSeconds(int doclingTimeoutSeconds) {
        this.doclingTimeoutSeconds = doclingTimeoutSeconds;
    }

    public boolean isDoclingFallbackToOpenDataLoader() {
        return doclingFallbackToOpenDataLoader;
    }

    public void setDoclingFallbackToOpenDataLoader(boolean doclingFallbackToOpenDataLoader) {
        this.doclingFallbackToOpenDataLoader = doclingFallbackToOpenDataLoader;
    }

    public boolean isDoclingDoOcr() {
        return doclingDoOcr;
    }

    public void setDoclingDoOcr(boolean doclingDoOcr) {
        this.doclingDoOcr = doclingDoOcr;
    }

    public String getDoclingPageBreakPlaceholder() {
        return doclingPageBreakPlaceholder;
    }

    public void setDoclingPageBreakPlaceholder(String doclingPageBreakPlaceholder) {
        this.doclingPageBreakPlaceholder = doclingPageBreakPlaceholder;
    }

    public CloudRetry getCloud() {
        return cloud;
    }

    public void setCloud(CloudRetry cloud) {
        this.cloud = cloud != null ? cloud : new CloudRetry();
    }

    public Mistral getMistral() {
        return mistral;
    }

    public void setMistral(Mistral mistral) {
        this.mistral = mistral != null ? mistral : new Mistral();
    }

    /**
     * Validates and normalizes an extractor backend identifier.
     *
     * @param value extractor name to validate
     * @return normalized lowercase extractor name ({@code opendataloader}, {@code docling}, or {@code mistral-ocr})
     * @throws IllegalArgumentException if {@code value} is null, blank, or unsupported
     */
    public static String validateExtractor(String value) {
        String normalized = normalizeExtractorId(value);
        if (EXTRACTOR_OPENDATALOADER.equals(normalized)
                || EXTRACTOR_DOCLING.equals(normalized)
                || EXTRACTOR_MISTRAL_OCR.equals(normalized)) {
            return normalized;
        }
        throw new IllegalArgumentException(
                "Unsupported PDF extractor '%s'; expected '%s', '%s', or '%s'"
                        .formatted(value, EXTRACTOR_OPENDATALOADER, EXTRACTOR_DOCLING, EXTRACTOR_MISTRAL_OCR));
    }

    /**
     * Normalizes an extractor identifier by trimming and lowercasing it.
     *
     * @param value raw extractor identifier
     * @return normalized lowercase identifier (empty string if {@code value} is {@code null})
     */
    public static String normalizeExtractorId(String value) {
        return normalize(value);
    }

    /**
     * Validates and normalizes an OpenDataLoader reading order mode.
     *
     * @param value reading order value to validate
     * @return normalized lowercase reading order ({@code xycut} or {@code off})
     * @throws IllegalArgumentException if {@code value} is null, blank, or unsupported
     */
    public static String validateReadingOrder(String value) {
        String normalized = normalize(value);
        if (READING_ORDER_XYCUT.equals(normalized) || READING_ORDER_OFF.equals(normalized)) {
            return normalized;
        }
        throw new IllegalArgumentException(
                "Unsupported PDF reading order '%s'; expected '%s' or '%s'"
                        .formatted(value, READING_ORDER_XYCUT, READING_ORDER_OFF));
    }

    /**
     * Resolves the effective extractor from an optional per-request override or the configured default.
     *
     * @param override optional override value
     * @return validated extractor identifier
     * @throws IllegalArgumentException if the effective value is unsupported
     */
    public String resolveExtractor(String override) {
        String candidate = (override != null && !override.isBlank()) ? override : extractor;
        return validateExtractor(candidate);
    }

    /**
     * Resolves the effective reading order from an optional per-request override or the configured default.
     *
     * @param override optional override value
     * @return validated reading order mode
     * @throws IllegalArgumentException if the effective value is unsupported
     */
    public String resolveReadingOrder(String override) {
        String candidate = (override != null && !override.isBlank()) ? override : readingOrder;
        return validateReadingOrder(candidate);
    }

    /**
     * Resolves whether to use the PDF structure tree from an optional override or the configured default.
     *
     * @param override optional override flag
     * @return effective {@code useStructTree} setting
     */
    public boolean resolveUseStructTree(Boolean override) {
        return override != null ? override : useStructTree;
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    /**
     * Shared retry/backoff configuration for cloud PDF-to-Markdown API calls under {@code ruleslawyer.pdf.cloud}.
     */
    public static class CloudRetry {

        /** Maximum retry attempts for HTTP 429/502/503/504 and transient network errors. */
        private int maxRetries = 4;

        /** Initial exponential backoff delay in milliseconds when no {@code Retry-After} header is returned. */
        private long initialRetryDelayMs = 1000L;

        /** Upper cap in milliseconds for both {@code Retry-After} hints and exponential backoff. */
        private long maxRetryDelayMs = 30_000L;

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }

        public long getInitialRetryDelayMs() {
            return initialRetryDelayMs;
        }

        public void setInitialRetryDelayMs(long initialRetryDelayMs) {
            this.initialRetryDelayMs = initialRetryDelayMs;
        }

        public long getMaxRetryDelayMs() {
            return maxRetryDelayMs;
        }

        public void setMaxRetryDelayMs(long maxRetryDelayMs) {
            this.maxRetryDelayMs = maxRetryDelayMs;
        }
    }

    /**
     * Configuration settings for the Mistral OCR cloud extractor under {@code ruleslawyer.pdf.mistral}.
     */
    public static class Mistral {

        /** Mistral API key (defaults to {@code "disabled"}). */
        private String apiKey = "disabled";

        /** Base URL of the Mistral API. */
        private String baseUrl = "https://api.mistral.ai";

        /** Mistral OCR model identifier. */
        private String model = "mistral-ocr-latest";

        /** Overall timeout deadline in seconds across upload, chunk splitting, retries, and OCR requests. */
        private int timeoutSeconds = 600;

        /** Maximum byte size per PDF chunk sent to Mistral (40 MiB safety margin below Mistral's 50 MB limit). */
        private long maxChunkBytes = 40L * 1024L * 1024L;

        /** Maximum page count per PDF chunk sent to Mistral. */
        private int maxPagesPerChunk = 500;

        /** Whether to delete uploaded temporary PDFs from Mistral after OCR completes. */
        private boolean deleteUploadedFile = true;

        /** Whether runtime failures from Mistral OCR should fall back to OpenDataLoader. */
        private boolean fallbackToOpenDataLoader = false;

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public int getTimeoutSeconds() {
            return timeoutSeconds;
        }

        public void setTimeoutSeconds(int timeoutSeconds) {
            this.timeoutSeconds = timeoutSeconds;
        }

        public long getMaxChunkBytes() {
            return maxChunkBytes;
        }

        public void setMaxChunkBytes(long maxChunkBytes) {
            this.maxChunkBytes = maxChunkBytes;
        }

        public int getMaxPagesPerChunk() {
            return maxPagesPerChunk;
        }

        public void setMaxPagesPerChunk(int maxPagesPerChunk) {
            this.maxPagesPerChunk = maxPagesPerChunk;
        }

        public boolean isDeleteUploadedFile() {
            return deleteUploadedFile;
        }

        public void setDeleteUploadedFile(boolean deleteUploadedFile) {
            this.deleteUploadedFile = deleteUploadedFile;
        }

        public boolean isFallbackToOpenDataLoader() {
            return fallbackToOpenDataLoader;
        }

        public void setFallbackToOpenDataLoader(boolean fallbackToOpenDataLoader) {
            this.fallbackToOpenDataLoader = fallbackToOpenDataLoader;
        }
    }
}
