package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.Rulebook;

import java.time.Instant;

/**
 * Summary metadata view of an imported rulebook.
 *
 * @param id             unique identifier of the rulebook
 * @param title          display title of the rulebook
 * @param gameSystem     tabletop game system name
 * @param language       PostgreSQL full-text search language configuration (e.g. {@code "english"}, {@code "german"})
 * @param pageCount      total page count of the source document
 * @param embeddingModel identifier of the embedding model used, or {@code null} if not embedded
 * @param createdAt      timestamp when the rulebook was created
 */
public record RulebookSummary(
        Long id,
        String title,
        String gameSystem,
        String language,
        int pageCount,
        String embeddingModel,
        Instant createdAt
) {
    /**
     * Converts a {@link Rulebook} entity into a {@link RulebookSummary} projection.
     *
     * @param rulebook rulebook entity to summarize
     * @return summary DTO populated from the entity's metadata
     */
    public static RulebookSummary from(Rulebook rulebook) {
        return new RulebookSummary(
                rulebook.getId(),
                rulebook.getTitle(),
                rulebook.getGameSystem(),
                rulebook.getLanguage(),
                rulebook.getPageCount(),
                rulebook.getEmbeddingModel(),
                rulebook.getCreatedAt()
        );
    }
}
