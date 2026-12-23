package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties controlling embedding generation and batching under
 * {@code ruleslawyer.embedding}.
 */
@Component
@ConfigurationProperties("ruleslawyer.embedding")
public class EmbeddingProperties {

    /**
     * Expected vector dimensionality of the active embedding model (defaults to {@code 384}).
     */
    private int dimensions = 384;

    /**
     * Maximum number of texts submitted to the embedding model in a single request (defaults to {@code 64}).
     */
    private int batchSize = 64;

    /**
     * Optional prefix prepended to search queries before embedding; when {@code null}, defaults to
     * {@code "query: "} for Transformers E5 models and an empty string otherwise.
     */
    private String queryPrefix;

    /**
     * Optional prefix prepended to rulebook chunks before embedding; when {@code null}, defaults to
     * {@code "passage: "} for Transformers E5 models and an empty string otherwise.
     */
    private String documentPrefix;

    /**
     * Maximum number of retry attempts per batch when the embedding provider returns a rate-limit error
     * (defaults to {@code 6}).
     */
    private int maxRetries = 6;

    /**
     * Initial exponential backoff delay in milliseconds when a rate-limit error does not specify a retry
     * delay hint (defaults to {@code 2000}).
     */
    private long initialRetryDelayMs = 2000L;

    /**
     * Upper bound in milliseconds for any retry backoff or parsed provider retry delay (defaults to {@code 60000}).
     */
    private long maxRetryDelayMs = 60_000L;

    /**
     * Optional delay in milliseconds inserted between consecutive embedding batches to smooth request rate
     * (defaults to {@code 0}).
     */
    private long batchDelayMs = 0L;

    public int getDimensions() {
        return dimensions;
    }

    public void setDimensions(int dimensions) {
        this.dimensions = dimensions;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public String getQueryPrefix() {
        return queryPrefix;
    }

    public void setQueryPrefix(String queryPrefix) {
        this.queryPrefix = queryPrefix;
    }

    public String getDocumentPrefix() {
        return documentPrefix;
    }

    public void setDocumentPrefix(String documentPrefix) {
        this.documentPrefix = documentPrefix;
    }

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

    public long getBatchDelayMs() {
        return batchDelayMs;
    }

    public void setBatchDelayMs(long batchDelayMs) {
        this.batchDelayMs = batchDelayMs;
    }
}
