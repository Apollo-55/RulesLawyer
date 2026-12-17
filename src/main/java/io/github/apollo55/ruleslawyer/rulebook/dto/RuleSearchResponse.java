package io.github.apollo55.ruleslawyer.rulebook.dto;

import java.util.List;

/**
 * Paginated search response containing matching rule chunks for a query.
 *
 * @param query   normalized search query string
 * @param page    0-based page index of the returned results
 * @param size    maximum number of hits requested per page
 * @param hasMore {@code true} if additional hits exist beyond this page
 * @param hits    ordered list of matching rule chunk hits for the current page
 */
public record RuleSearchResponse(
        String query,
        int page,
        int size,
        boolean hasMore,
        List<RuleSearchHit> hits
) {}
