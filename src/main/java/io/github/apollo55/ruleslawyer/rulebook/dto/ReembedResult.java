package io.github.apollo55.ruleslawyer.rulebook.dto;

public record ReembedResult(
        Long rulebookId,
        String embeddingModel,
        int chunksEmbedded
) {}
