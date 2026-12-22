package io.github.apollo55.ruleslawyer.rulebook.dto;

import java.util.List;

/**
 * Table-of-contents listing for a rulebook.
 *
 * @param rulebookId    identifier of the rulebook
 * @param rulebookTitle display title of the rulebook
 * @param totalEntries  total number of matching entries before offset/limit slicing
 * @param truncated     {@code true} when additional matching entries remain beyond the returned slice
 * @param entries       ordered list of section entries in this page of the table of contents
 */
public record RulebookTocResponse(
        Long rulebookId,
        String rulebookTitle,
        int totalEntries,
        boolean truncated,
        List<TocEntryResponse> entries
) {}
