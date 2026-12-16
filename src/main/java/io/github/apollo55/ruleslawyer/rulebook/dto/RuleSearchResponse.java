package io.github.apollo55.ruleslawyer.rulebook.dto;

import java.util.List;

public record RuleSearchResponse(
        String query,
        int page,
        int size,
        boolean hasMore,
        List<RuleSearchHit> hits
) {}
