package io.github.apollo55.ruleslawyer.rulebook.dto;

/**
 * Assembled section content response for a rulebook section (optionally including its subsections).
 *
 * @param rulebookId    identifier of the owning rulebook
 * @param rulebookTitle display title of the owning rulebook
 * @param sectionId     unique identifier of the requested section
 * @param level         ATX heading depth ({@code 1}–{@code 6}), or {@code 1} for preamble/fallback sections
 * @param title         section heading title
 * @param sectionPath   hierarchical {@code " > "}-joined heading path of the section
 * @param startPage     1-based earliest page number across the returned section span, or {@code null} if unknown
 * @param endPage       1-based latest page number across the returned section span, or {@code null} if unknown
 * @param content       concatenated text content of all chunks included in the section
 */
public record RuleSectionResponse(
        Long rulebookId,
        String rulebookTitle,
        Long sectionId,
        int level,
        String title,
        String sectionPath,
        Integer startPage,
        Integer endPage,
        String content
) {}
