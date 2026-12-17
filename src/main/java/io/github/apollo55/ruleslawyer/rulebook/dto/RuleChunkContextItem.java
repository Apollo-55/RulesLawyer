package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;

/**
 * Lightweight chunk projection used to return neighboring context before or after a target chunk.
 *
 * @param chunkId      unique identifier of the chunk
 * @param chunkIndex   0-based document-wide index of the chunk
 * @param sectionId    identifier of the enclosing section, or {@code null} if unassociated
 * @param sectionTitle title of the enclosing section
 * @param sectionPath  hierarchical {@code " > "}-joined heading path of the enclosing section
 * @param pageNumber   1-based starting page number of the chunk, or {@code null} if unknown
 * @param content      chunk text content
 */
public record RuleChunkContextItem(
        Long chunkId,
        int chunkIndex,
        Long sectionId,
        String sectionTitle,
        String sectionPath,
        Integer pageNumber,
        String content
) {
    /**
     * Creates a {@link RuleChunkContextItem} from a {@link RuleChunk} entity.
     *
     * @param chunk chunk entity to project
     * @return context item containing the chunk's position, section metadata, and text
     */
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
