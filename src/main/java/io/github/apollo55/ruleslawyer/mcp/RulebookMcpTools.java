package io.github.apollo55.ruleslawyer.mcp;

import io.github.apollo55.ruleslawyer.rulebook.dto.RulePageResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookService;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class RulebookMcpTools {

    private final RulebookService rulebookService;

    public RulebookMcpTools(RulebookService rulebookService) {
        this.rulebookService = rulebookService;
    }

    @Tool(
            name = "list_rulebooks",
            description = "List all available tabletop RPG rulebooks loaded in RulesLawyer, optionally filtered by game system."
    )
    public List<RulebookSummary> listRulebooks(
            @ToolParam(description = "Optional game system filter (e.g. 'D&D 5e'). Leave empty to list all.", required = false)
            String gameSystem
    ) {
        return rulebookService.listRulebooks(gameSystem);
    }

    @Tool(
            name = "search_rules",
            description = "Search uploaded rulebooks for rules, keywords, or mechanics. Returns matching text excerpts with exact page numbers and a hasMore flag for pagination."
    )
    public RuleSearchResponse searchRules(
            @ToolParam(description = "Keyword or phrase to search for (e.g. 'falling damage', 'grapple').")
            String query,
            @ToolParam(description = "Optional rulebook ID from list_rulebooks. Leave empty to search across all rulebooks.", required = false)
            Long rulebookId,
            @ToolParam(description = "Zero-based result page index (default 0). Increment if hasMore is true.", required = false)
            Integer page,
            @ToolParam(description = "Maximum number of hits to return (default 10, max 25).", required = false)
            Integer maxResults
    ) {
        return rulebookService.searchRules(rulebookId, query, page, maxResults);
    }

    @Tool(
            name = "get_rule_page",
            description = "Retrieve the full extracted text of a specific page from a rulebook for complete context."
    )
    public RulePageResponse getRulePage(
            @ToolParam(description = "The rulebook ID from list_rulebooks or search_rules.")
            Long rulebookId,
            @ToolParam(description = "1-based page number to read.")
            int pageNumber
    ) {
        return rulebookService.getPage(rulebookId, pageNumber);
    }
}
