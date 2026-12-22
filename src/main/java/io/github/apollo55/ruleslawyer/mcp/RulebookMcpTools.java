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

/**
 * Spring AI MCP tool definitions exposing tabletop RPG rulebook discovery, search,
 * table-of-contents navigation, and chunk/section retrieval to AI clients.
 */
@Component
public class RulebookMcpTools {

    private final RulebookService rulebookService;

    /**
     * Creates an MCP tool adapter backed by the given {@link RulebookService}.
     *
     * @param rulebookService service handling rulebook queries and retrieval
     */
    public RulebookMcpTools(RulebookService rulebookService) {
        this.rulebookService = rulebookService;
    }

    /**
     * Lists available rulebooks, optionally filtered by game system.
     *
     * @param gameSystem optional game system name (case-insensitive); {@code null} or blank lists all rulebooks
     * @return ordered list of matching rulebook summaries
     */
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

    /**
     * Searches uploaded rulebooks for keywords, phrases, or natural-language rules questions.
     *
     * @param query      keyword, phrase, or question to search for; must not be blank
     * @param rulebookId optional rulebook ID to restrict search scope, or {@code null} to search all rulebooks
     * @param page       optional 0-based page index; defaults to {@code 0} when {@code null} or negative
     * @param maxResults optional maximum number of hits per page (defaults to 10, clamped to 25)
     * @param mode       optional search mode; defaults to {@link SearchMode#HYBRID} when omitted
     * @return paginated search results containing matching chunks, locations, and scores
     * @throws IllegalArgumentException if {@code query} is {@code null} or blank
     * @throws IllegalStateException    if {@link SearchMode#SEMANTIC} is requested while embeddings are disabled
     */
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
        // Default to HYBRID when MCP clients omit the optional mode parameter.
        SearchMode effectiveMode = mode != null ? mode : SearchMode.HYBRID;
        return rulebookService.searchRules(rulebookId, query, page, maxResults, effectiveMode);
    }

    /**
     * Retrieves a filtered and bounded slice of the hierarchical table of contents for a rulebook.
     *
     * @param rulebookId identifier of the rulebook to inspect
     * @param query      optional case-insensitive substring filter on title or section path
     * @param maxDepth   optional maximum heading depth (inclusive)
     * @param limit      optional maximum number of entries to return (default 100, max 500)
     * @param offset     optional 0-based start offset into the matching entries (default 0)
     * @return table of contents listing match totals, truncation flag, and section entries
     * @throws IllegalArgumentException                                                      if {@code rulebookId} is {@code null}
     * @throws io.github.apollo55.ruleslawyer.rulebook.service.RulebookNotFoundException     if no rulebook exists with {@code rulebookId}
     */
    @Tool(
            name = "get_rulebook_toc",
            description = "Get a filtered and bounded table of contents (chapters and sections with sectionId, heading level, sectionPath, and optional page numbers) of a rulebook to locate sections before reading them. Supports optional query (case-insensitive substring match on title/sectionPath), maxDepth, limit (default 100, max 500), and offset. Returns totalEntries and truncated so you can narrow with query or paginate with offset."
    )
    public RulebookTocResponse getRulebookToc(
            @ToolParam(description = "The rulebook ID from list_rulebooks.")
            Long rulebookId,
            @ToolParam(description = "Optional case-insensitive substring filter matched against section title and sectionPath.", required = false)
            String query,
            @ToolParam(description = "Optional maximum heading depth to include (e.g. 1 or 2).", required = false)
            Integer maxDepth,
            @ToolParam(description = "Optional maximum number of entries to return (default 100, max 500).", required = false)
            Integer limit,
            @ToolParam(description = "Optional zero-based offset into the matching entries (default 0).", required = false)
            Integer offset
    ) {
        return rulebookService.getToc(rulebookId, query, maxDepth, limit, offset);
    }

    /**
     * Retrieves a size-bounded page of a specific section's Markdown content, optionally including nested subsections.
     *
     * @param rulebookId         identifier of the rulebook
     * @param sectionId          identifier of the target section within {@code rulebookId}
     * @param includeSubsections whether to include nested child subsections; defaults to {@code true} when {@code null}
     * @param maxChars           optional soft character cap per response (default 12000, max 50000)
     * @param offsetChunks       optional 0-based chunk offset for pagination (default 0)
     * @return assembled section Markdown content, page range metadata, and pagination state
     * @throws IllegalArgumentException                                                          if {@code rulebookId} or {@code sectionId} is {@code null}
     * @throws io.github.apollo55.ruleslawyer.rulebook.service.RulebookNotFoundException         if no rulebook exists with {@code rulebookId}
     * @throws io.github.apollo55.ruleslawyer.rulebook.service.RulebookSectionNotFoundException  if {@code sectionId} does not belong to {@code rulebookId}
     */
    @Tool(
            name = "get_rulebook_section",
            description = "Retrieve the Markdown content of a chapter or section by sectionId (from get_rulebook_toc or search_rules), optionally including its subsections. Responses are capped at chunk boundaries using maxChars (default 12000, max 50000) and support pagination via offsetChunks. If truncated is true, call again with offsetChunks set to nextOffsetChunks."
    )
    public RuleSectionResponse getRulebookSection(
            @ToolParam(description = "The rulebook ID from list_rulebooks or search_rules.")
            Long rulebookId,
            @ToolParam(description = "The section ID from get_rulebook_toc or search_rules.")
            Long sectionId,
            @ToolParam(description = "Whether to include nested subsections under this section (default true).", required = false)
            Boolean includeSubsections,
            @ToolParam(description = "Optional soft maximum character length per response (default 12000, max 50000).", required = false)
            Integer maxChars,
            @ToolParam(description = "Optional zero-based chunk offset for paginating large sections (default 0). Pass nextOffsetChunks when truncated is true.", required = false)
            Integer offsetChunks
    ) {
        // Default to including subsections when the optional MCP flag is omitted.
        return rulebookService.getSection(
                rulebookId,
                sectionId,
                includeSubsections == null || includeSubsections,
                maxChars,
                offsetChunks
        );
    }

    /**
     * Retrieves a specific text chunk along with optional neighboring chunks for local context.
     *
     * @param rulebookId identifier of the rulebook
     * @param chunkId    identifier of the target chunk
     * @param context    optional number of neighboring chunks before and after (clamped to 0–3; defaults to 0)
     * @return target chunk content, metadata, and surrounding context chunks
     * @throws IllegalArgumentException                                                     if {@code rulebookId} or {@code chunkId} is {@code null}
     * @throws io.github.apollo55.ruleslawyer.rulebook.service.RulebookNotFoundException    if no rulebook exists with {@code rulebookId}
     * @throws io.github.apollo55.ruleslawyer.rulebook.service.RuleChunkNotFoundException   if {@code chunkId} does not belong to {@code rulebookId}
     */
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
