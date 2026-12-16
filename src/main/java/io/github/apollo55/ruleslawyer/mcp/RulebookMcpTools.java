package io.github.apollo55.ruleslawyer.mcp;

import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSectionResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookTocResponse;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookService;
import io.github.apollo55.ruleslawyer.rulebook.service.SearchMode;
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
            description = "Search uploaded rulebooks for rules, keywords, or mechanics. Supports HYBRID (default, keyword + semantic), KEYWORD (exact RPG terms, dice expressions, numbers), and SEMANTIC (natural language and cross-language) modes. Returns matching Markdown chunks with chunkId, sectionId, sectionPath, optional pageNumber, score, and a hasMore flag for pagination."
    )
    public RuleSearchResponse searchRules(
            @ToolParam(description = "Keyword, phrase, or natural-language question to search for (e.g. 'falling damage', 'grapple', 'how does falling work').")
            String query,
            @ToolParam(description = "Optional rulebook ID from list_rulebooks. Leave empty to search across all rulebooks.", required = false)
            Long rulebookId,
            @ToolParam(description = "Zero-based result page index (default 0). Increment if hasMore is true.", required = false)
            Integer page,
            @ToolParam(description = "Maximum number of hits to return (default 10, max 25).", required = false)
            Integer maxResults,
            @ToolParam(description = "Optional search mode: HYBRID (default), KEYWORD, or SEMANTIC.", required = false)
            SearchMode mode
    ) {
        SearchMode effectiveMode = mode != null ? mode : SearchMode.HYBRID;
        return rulebookService.searchRules(rulebookId, query, page, maxResults, effectiveMode);
    }

    @Tool(
            name = "get_rulebook_toc",
            description = "Get the table of contents (chapters and sections with sectionId, heading level, sectionPath, and optional page numbers) of a rulebook to locate sections before reading them."
    )
    public RulebookTocResponse getRulebookToc(
            @ToolParam(description = "The rulebook ID from list_rulebooks.")
            Long rulebookId
    ) {
        return rulebookService.getToc(rulebookId);
    }

    @Tool(
            name = "get_rulebook_section",
            description = "Retrieve the full Markdown content of a chapter or section by sectionId (from get_rulebook_toc or search_rules), optionally including its subsections."
    )
    public RuleSectionResponse getRulebookSection(
            @ToolParam(description = "The rulebook ID from list_rulebooks or search_rules.")
            Long rulebookId,
            @ToolParam(description = "The section ID from get_rulebook_toc or search_rules.")
            Long sectionId,
            @ToolParam(description = "Whether to include nested subsections under this section (default true).", required = false)
            Boolean includeSubsections
    ) {
        return rulebookService.getSection(rulebookId, sectionId, includeSubsections == null || includeSubsections);
    }

    @Tool(
            name = "get_rule_chunk",
            description = "Retrieve a specific paragraph/chunk by chunkId (from search_rules), optionally with neighboring chunks before and after for local context."
    )
    public RuleChunkResponse getRuleChunk(
            @ToolParam(description = "The rulebook ID from list_rulebooks or search_rules.")
            Long rulebookId,
            @ToolParam(description = "The chunk ID from search_rules.")
            Long chunkId,
            @ToolParam(description = "Number of neighboring chunks to include before and after (0-3, default 0).", required = false)
            Integer context
    ) {
        return rulebookService.getChunk(rulebookId, chunkId, context);
    }
}
