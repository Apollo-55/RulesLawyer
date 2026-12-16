package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;

public record RuleSearchHit(
        Long rulebookId,
        String rulebookTitle,
        String gameSystem,
        Long chunkId,
        int chunkIndex,
        Long sectionId,
        String sectionTitle,
        String sectionPath,
        Integer pageNumber,
        String content,
        Double score
) {
    public static RuleSearchHit from(RuleChunk chunk) {
        return from(chunk, null);
    }

    public static RuleSearchHit from(RuleChunk chunk, Double score) {
        return new RuleSearchHit(
                chunk.getRulebook().getId(),
                chunk.getRulebook().getTitle(),
                chunk.getRulebook().getGameSystem(),
                chunk.getId(),
                chunk.getChunkIndex(),
                chunk.getSection() != null ? chunk.getSection().getId() : null,
                chunk.getSectionTitle(),
                chunk.getSectionPath(),
                chunk.getPageNumber(),
                chunk.getContent(),
                score
        );
    }
}
