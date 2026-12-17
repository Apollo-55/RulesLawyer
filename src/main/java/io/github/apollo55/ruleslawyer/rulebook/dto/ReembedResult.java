package io.github.apollo55.ruleslawyer.rulebook.dto;

/**
 * Result summary returned after regenerating vector embeddings for a rulebook's chunks.
 *
 * @param rulebookId     identifier of the re-embedded rulebook
 * @param embeddingModel identifier of the active embedding model used
 * @param chunksEmbedded total number of chunks embedded for the rulebook
 */
public record ReembedResult(
        Long rulebookId,
        String embeddingModel,
        int chunksEmbedded
) {}
