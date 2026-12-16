package io.github.apollo55.ruleslawyer.rulebook.dto;

public record RulePageResponse(
        Long rulebookId,
        String rulebookTitle,
        int pageNumber,
        String content
) {}
