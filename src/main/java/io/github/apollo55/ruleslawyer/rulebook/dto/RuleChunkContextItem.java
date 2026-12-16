package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;

public record RuleChunkContextItem(
        Long chunkId,
        int chunkIndex,
        Long sectionId,
        String sectionTitle,
        String sectionPath,
        Integer pageNumber,
        String content
) {
    public static RuleChunkContextItem from(RuleChunk chunk) {
        return new RuleChunkContextItem(
                chunk.getId(),
                chunk.getChunkIndex(),
                chunk.getSection() != null ? chunk.getSection().getId() : null,
                chunk.getSectionTitle(),
                chunk.getSectionPath(),
                chunk.getPageNumber(),
                chunk.getContent()
        );
    }
}
