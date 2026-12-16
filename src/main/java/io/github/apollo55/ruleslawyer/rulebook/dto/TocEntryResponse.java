package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.RulebookSection;

public record TocEntryResponse(
        Long sectionId,
        int level,
        String title,
        String sectionPath,
        Integer startPage,
        Integer endPage
) {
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
