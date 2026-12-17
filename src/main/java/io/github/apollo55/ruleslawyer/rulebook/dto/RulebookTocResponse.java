package io.github.apollo55.ruleslawyer.rulebook.dto;

import java.util.List;

/**
 * Table-of-contents listing for a rulebook.
 *
 * @param rulebookId    identifier of the rulebook
 * @param rulebookTitle display title of the rulebook
 * @param entries       ordered list of section entries in the table of contents
 */
public record RulebookTocResponse(
        Long rulebookId,
        String rulebookTitle,
        List<TocEntryResponse> entries
) {}
