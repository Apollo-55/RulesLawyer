package io.github.apollo55.ruleslawyer.mcp;

import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkContextItem;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchHit;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSectionResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookTocResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.TocEntryResponse;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookService;
import io.github.apollo55.ruleslawyer.rulebook.service.SearchMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RulebookMcpToolsTest {

    @Mock
    private RulebookService rulebookService;

    @InjectMocks
    private RulebookMcpTools tools;

    @Test
    void listRulebooks_delegatesWithGameSystemFilter() {
        List<RulebookSummary> expected = List.of(
                new RulebookSummary(1L, "Player's Handbook", "D&D 5e", "english", 320, "test-model", Instant.parse("2026-01-01T00:00:00Z"))
        );
        when(rulebookService.listRulebooks("D&D 5e")).thenReturn(expected);

        List<RulebookSummary> result = tools.listRulebooks("D&D 5e");

        assertThat(result).isEqualTo(expected);
        verify(rulebookService).listRulebooks("D&D 5e");
    }

    @Test
    void listRulebooks_passesNullWhenGameSystemOmitted() {
        List<RulebookSummary> expected = List.of(
                new RulebookSummary(1L, "Player's Handbook", "D&D 5e", "english", 320, "test-model", Instant.parse("2026-01-01T00:00:00Z")),
                new RulebookSummary(2L, "Core Rulebook", "Pathfinder 2e", "english", 640, "test-model", Instant.parse("2026-01-02T00:00:00Z"))
        );
        when(rulebookService.listRulebooks(null)).thenReturn(expected);

        List<RulebookSummary> result = tools.listRulebooks(null);

        assertThat(result).isEqualTo(expected);
        verify(rulebookService).listRulebooks(null);
    }

    @Test
    void searchRules_delegatesAllParametersInServiceOrder() {
        RuleSearchResponse expected = new RuleSearchResponse(
                "falling damage",
                1,
                5,
                true,
                List.of(new RuleSearchHit(
                        42L,
                        "Player's Handbook",
                        "D&D 5e",
                        99L,
                        0,
                        12L,
                        "Falling [Hazard]",
                        "Combat > Falling [Hazard]",
                        183,
                        "A creature takes 1d6 bludgeoning damage...",
                        0.032
                ))
        );
        when(rulebookService.searchRules(42L, "falling damage", 1, 5, SearchMode.KEYWORD)).thenReturn(expected);

        RuleSearchResponse result = tools.searchRules("falling damage", 42L, 1, 5, SearchMode.KEYWORD);

        assertThat(result).isEqualTo(expected);
        assertThat(result.hits().getFirst().score()).isEqualTo(0.032);
        verify(rulebookService).searchRules(42L, "falling damage", 1, 5, SearchMode.KEYWORD);
    }

    @Test
    void searchRules_passesThroughNullOptionalParametersAndDefaultsModeToHybrid() {
        RuleSearchResponse expected = new RuleSearchResponse("grapple", 0, 10, false, List.of());
        when(rulebookService.searchRules(null, "grapple", null, null, SearchMode.HYBRID)).thenReturn(expected);

        RuleSearchResponse result = tools.searchRules("grapple", null, null, null, null);

        assertThat(result).isEqualTo(expected);
        verify(rulebookService).searchRules(null, "grapple", null, null, SearchMode.HYBRID);
    }

    @Test
    void getRulebookToc_delegatesRulebookIdAndOptionalFilters() {
        RulebookTocResponse expected = new RulebookTocResponse(
                7L,
                "Player's Handbook",
                1,
                false,
                List.of(new TocEntryResponse(10L, 1, "Combat", "Combat", 180, 195))
        );
        when(rulebookService.getToc(7L, "Combat", 2, 50, 10)).thenReturn(expected);

        RulebookTocResponse result = tools.getRulebookToc(7L, "Combat", 2, 50, 10);

        assertThat(result).isEqualTo(expected);
        verify(rulebookService).getToc(7L, "Combat", 2, 50, 10);
    }

    @Test
    void getRulebookSection_delegatesWithDefaultIncludeSubsectionsTrueAndPaginationParams() {
        RuleSectionResponse expected = new RuleSectionResponse(
                7L,
                "Player's Handbook",
                10L,
                1,
                "Combat",
                "Combat",
                180,
                195,
                3,
                1,
                1,
                true,
                2,
                "# Combat\n\nInitiative..."
        );
        when(rulebookService.getSection(7L, 10L, true, 5000, 1)).thenReturn(expected);

        RuleSectionResponse result = tools.getRulebookSection(7L, 10L, null, 5000, 1);

        assertThat(result).isEqualTo(expected);
        verify(rulebookService).getSection(7L, 10L, true, 5000, 1);
    }

    @Test
    void getRuleChunk_delegatesWithContext() {
        RuleChunkResponse expected = new RuleChunkResponse(
                7L,
                "Player's Handbook",
                99L,
                4,
                10L,
                "Combat",
                "Combat",
                182,
                "Falling damage...",
                List.of(new RuleChunkContextItem(98L, 3, 10L, "Combat", "Combat", 182, "Before...")),
                List.of()
        );
        when(rulebookService.getChunk(7L, 99L, 1)).thenReturn(expected);

        RuleChunkResponse result = tools.getRuleChunk(7L, 99L, 1);

        assertThat(result).isEqualTo(expected);
        verify(rulebookService).getChunk(7L, 99L, 1);
    }

    @Test
    void mcpToolAnnotations_defineExpectedNamesAndParameterMetadata() throws NoSuchMethodException {
        Method listMethod = RulebookMcpTools.class.getMethod("listRulebooks", String.class);
        Tool listTool = listMethod.getAnnotation(Tool.class);
        assertThat(listTool).isNotNull();
        assertThat(listTool.name()).isEqualTo("list_rulebooks");
        assertThat(listTool.description()).isNotBlank();
        assertThat(listMethod.getParameters()[0].getAnnotation(ToolParam.class).required()).isFalse();

        Method searchMethod = RulebookMcpTools.class.getMethod("searchRules", String.class, Long.class, Integer.class, Integer.class, SearchMode.class);
        Tool searchTool = searchMethod.getAnnotation(Tool.class);
        assertThat(searchTool).isNotNull();
        assertThat(searchTool.name()).isEqualTo("search_rules");
        assertThat(searchTool.description()).isNotBlank();
        Parameter[] searchParams = searchMethod.getParameters();
        assertThat(searchParams[0].getAnnotation(ToolParam.class).required()).isTrue();
        assertThat(searchParams[1].getAnnotation(ToolParam.class).required()).isFalse();
        assertThat(searchParams[2].getAnnotation(ToolParam.class).required()).isFalse();
        assertThat(searchParams[3].getAnnotation(ToolParam.class).required()).isFalse();
        assertThat(searchParams[4].getAnnotation(ToolParam.class).required()).isFalse();

        Method getTocMethod = RulebookMcpTools.class.getMethod(
                "getRulebookToc", Long.class, String.class, Integer.class, Integer.class, Integer.class);
        Tool getTocTool = getTocMethod.getAnnotation(Tool.class);
        assertThat(getTocTool).isNotNull();
        assertThat(getTocTool.name()).isEqualTo("get_rulebook_toc");
        assertThat(getTocTool.description()).isNotBlank();
        Parameter[] tocParams = getTocMethod.getParameters();
        assertThat(tocParams[0].getAnnotation(ToolParam.class).required()).isTrue();
        assertThat(tocParams[1].getAnnotation(ToolParam.class).required()).isFalse();
        assertThat(tocParams[2].getAnnotation(ToolParam.class).required()).isFalse();
        assertThat(tocParams[3].getAnnotation(ToolParam.class).required()).isFalse();
        assertThat(tocParams[4].getAnnotation(ToolParam.class).required()).isFalse();

        Method getSectionMethod = RulebookMcpTools.class.getMethod(
                "getRulebookSection", Long.class, Long.class, Boolean.class, Integer.class, Integer.class);
        Tool getSectionTool = getSectionMethod.getAnnotation(Tool.class);
        assertThat(getSectionTool).isNotNull();
        assertThat(getSectionTool.name()).isEqualTo("get_rulebook_section");
        assertThat(getSectionTool.description()).isNotBlank();
        Parameter[] sectionParams = getSectionMethod.getParameters();
        assertThat(sectionParams[0].getAnnotation(ToolParam.class).required()).isTrue();
        assertThat(sectionParams[1].getAnnotation(ToolParam.class).required()).isTrue();
        assertThat(sectionParams[2].getAnnotation(ToolParam.class).required()).isFalse();
        assertThat(sectionParams[3].getAnnotation(ToolParam.class).required()).isFalse();
        assertThat(sectionParams[4].getAnnotation(ToolParam.class).required()).isFalse();

        Method getChunkMethod = RulebookMcpTools.class.getMethod("getRuleChunk", Long.class, Long.class, Integer.class);
        Tool getChunkTool = getChunkMethod.getAnnotation(Tool.class);
        assertThat(getChunkTool).isNotNull();
        assertThat(getChunkTool.name()).isEqualTo("get_rule_chunk");
        assertThat(getChunkTool.description()).isNotBlank();
        assertThat(getChunkMethod.getParameters()[0].getAnnotation(ToolParam.class).required()).isTrue();
        assertThat(getChunkMethod.getParameters()[1].getAnnotation(ToolParam.class).required()).isTrue();
        assertThat(getChunkMethod.getParameters()[2].getAnnotation(ToolParam.class).required()).isFalse();
    }
}
