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
}
