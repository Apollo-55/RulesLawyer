package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;

public record RuleSearchHit(
        Long rulebookId,
        String rulebookTitle,
        String gameSystem,
        int pageNumber,
        int chunkIndex,
        String content
) {
    public static RuleSearchHit from(RuleChunk chunk) {
        return new RuleSearchHit(
                chunk.getRulebook().getId(),
                chunk.getRulebook().getTitle(),
                chunk.getRulebook().getGameSystem(),
                chunk.getPageNumber(),
                chunk.getChunkIndex(),
                chunk.getContent()
        );
    }
}
