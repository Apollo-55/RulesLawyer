package io.github.apollo55.ruleslawyer.rulebook.dto;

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
