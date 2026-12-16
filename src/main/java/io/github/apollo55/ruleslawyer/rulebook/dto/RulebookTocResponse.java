package io.github.apollo55.ruleslawyer.rulebook.dto;

import java.util.List;

public record RulebookTocResponse(
        Long rulebookId,
        String rulebookTitle,
        List<TocEntryResponse> entries
) {}
