package io.github.apollo55.ruleslawyer.rulebook.dto;

public record RulebookMarkdownResponse(
        Long rulebookId,
        String rulebookTitle,
        String fileName,
        String content
) {}
