package io.github.apollo55.ruleslawyer.rulebook.dto;

/**
 * Full stored Markdown representation of a rulebook.
 *
 * @param rulebookId    identifier of the rulebook
 * @param rulebookTitle display title of the rulebook
 * @param fileName      stored Markdown filename or storage key
 * @param content       complete Markdown content of the rulebook
 */
public record RulebookMarkdownResponse(
        Long rulebookId,
        String rulebookTitle,
        String fileName,
        String content
) {}
