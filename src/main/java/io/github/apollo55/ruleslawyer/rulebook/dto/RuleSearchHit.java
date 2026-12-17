package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.RuleChunk;

/**
 * Single search hit representing a matching {@link RuleChunk} and its optional relevance score.
 *
 * @param rulebookId    identifier of the owning rulebook
 * @param rulebookTitle display title of the owning rulebook
 * @param gameSystem    tabletop game system of the owning rulebook
 * @param chunkId       unique identifier of the matching chunk
 * @param chunkIndex    0-based document-wide index of the chunk
 * @param sectionId     identifier of the enclosing section, or {@code null} if unassociated
 * @param sectionTitle  title of the enclosing section
 * @param sectionPath   hierarchical {@code " > "}-joined heading path of the enclosing section
 * @param pageNumber    1-based starting page number of the chunk, or {@code null} if unknown
 * @param content       matching chunk text content
 * @param score         relevance score computed by the search backend, or {@code null} when omitted
 */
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
    /**
     * Converts a {@link RuleChunk} entity into a {@link RuleSearchHit} without a relevance score.
     *
     * @param chunk matching chunk entity
     * @return search hit with a {@code null} score
     * @see #from(RuleChunk, Double)
     */
    public static RuleSearchHit from(RuleChunk chunk) {
        return from(chunk, null);
    }

    /**
     * Converts a {@link RuleChunk} entity into a {@link RuleSearchHit} with the given relevance score.
     *
     * @param chunk matching chunk entity
     * @param score relevance score from search ranking, or {@code null} if unavailable
     * @return populated search hit DTO
     */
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
