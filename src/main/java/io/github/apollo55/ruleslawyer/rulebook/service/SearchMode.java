package io.github.apollo55.ruleslawyer.rulebook.service;

/**
 * Ranking strategies supported when searching rulebook chunks.
 */
public enum SearchMode {
    /**
     * Combines keyword full-text matching and dense vector similarity using Reciprocal Rank Fusion
     * (RRF), falling back to keyword-only results when embeddings are disabled.
     */
    HYBRID,
    /**
     * Ranks chunks strictly by PostgreSQL full-text search with an {@code ILIKE} substring fallback.
     */
    KEYWORD,
    /**
     * Ranks chunks strictly by vector cosine similarity; requires an active embedding model.
     */
    SEMANTIC
}
