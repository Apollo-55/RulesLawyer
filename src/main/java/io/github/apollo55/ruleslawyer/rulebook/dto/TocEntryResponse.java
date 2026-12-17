package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.RulebookSection;

/**
 * Single section entry in a rulebook's table of contents.
 *
 * @param sectionId   unique identifier of the section
 * @param level       ATX heading depth ({@code 1}–{@code 6}), or {@code 1} for preamble/fallback sections
 * @param title       section heading title
 * @param sectionPath hierarchical {@code " > "}-joined heading path of the section
 * @param startPage   1-based starting page number, or {@code null} if unknown
 * @param endPage     1-based ending page number, or {@code null} if unknown
 */
public record TocEntryResponse(
        Long sectionId,
        int level,
        String title,
        String sectionPath,
        Integer startPage,
        Integer endPage
) {
    /**
     * Converts a {@link RulebookSection} entity into a {@link TocEntryResponse}.
     *
     * @param section section entity to convert
     * @return table-of-contents entry DTO
     */
    public static TocEntryResponse from(RulebookSection section) {
        return new TocEntryResponse(
                section.getId(),
                section.getLevel(),
                section.getTitle(),
                section.getSectionPath(),
                section.getStartPage(),
                section.getEndPage()
        );
    }
}
