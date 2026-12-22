package io.github.apollo55.ruleslawyer.mcp;

import io.github.apollo55.ruleslawyer.AbstractPostgresIntegrationTest;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSectionResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookTocResponse;
import io.github.apollo55.ruleslawyer.rulebook.repository.RulebookRepository;
import io.github.apollo55.ruleslawyer.rulebook.service.MarkdownStorageService;
import io.github.apollo55.ruleslawyer.rulebook.service.RulebookService;
import io.github.apollo55.ruleslawyer.rulebook.service.SearchMode;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class McpServerIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    @Qualifier("rulebookToolCallbackProvider")
    private ToolCallbackProvider toolCallbackProvider;

    @Autowired
    private RulebookMcpTools rulebookMcpTools;

    @Autowired
    private RulebookService rulebookService;

    @Autowired
    private RulebookRepository rulebookRepository;

    @Autowired
    private MarkdownStorageService markdownStorageService;

    @BeforeEach
    void setUp() {
        cleanUp();
    }

    @AfterEach
    void tearDown() {
        cleanUp();
    }

    private void cleanUp() {
        rulebookRepository.findAll().forEach(book -> markdownStorageService.deleteIfExists(book.getMarkdownFile()));
        rulebookRepository.deleteAll();
    }

    @Test
    void toolCallbackProvider_exposesAllFiveExpectedTools() {
        ToolCallback[] callbacks = toolCallbackProvider.getToolCallbacks();

        assertThat(callbacks)
                .hasSize(5)
                .extracting(callback -> callback.getToolDefinition().name())
                .containsExactlyInAnyOrder(
                        "list_rulebooks",
                        "search_rules",
                        "get_rulebook_toc",
                        "get_rulebook_section",
                        "get_rule_chunk"
                );

        assertThat(callbacks).allSatisfy(callback -> {
            assertThat(callback.getToolDefinition().description()).isNotBlank();
            assertThat(callback.getToolDefinition().inputSchema()).isNotBlank();
        });
    }

    @Test
    void mcpTools_endToEndFlow_listsSearchesAndReadsSectionsAndChunks() throws IOException {
        RulebookSummary dndBook = rulebookService.importRulebook(
                "Player Handbook",
                "D&D 5e",
                createSamplePdf(
                        "Combat Basics: Initiative determines the order of turns during combat.",
                        "Falling Damage: A creature takes 1d6 bludgeoning damage for every 10 feet it fell."
                )
        );
        RulebookSummary pfBook = rulebookService.importRulebook(
                "Core Rulebook",
                "Pathfinder 2e",
                createSamplePdf(
                        "Grapple Action: Attempt an Athletics check against the target Fortitude DC."
                )
        );

        List<RulebookSummary> allBooks = rulebookMcpTools.listRulebooks(null);
        assertThat(allBooks)
                .extracting(RulebookSummary::id)
                .containsExactlyInAnyOrder(dndBook.id(), pfBook.id());

        List<RulebookSummary> dndOnly = rulebookMcpTools.listRulebooks("D&D 5e");
        assertThat(dndOnly).hasSize(1);
        assertThat(dndOnly.getFirst().title()).isEqualTo("Player Handbook");
        assertThat(dndOnly.getFirst().pageCount()).isEqualTo(2);

        RuleSearchResponse fallingSearch = rulebookMcpTools.searchRules("falling damage", dndBook.id(), 0, 10, null);
        assertThat(fallingSearch.query()).isEqualTo("falling damage");
        assertThat(fallingSearch.hasMore()).isFalse();
        assertThat(fallingSearch.hits()).isNotEmpty();
        var hit = fallingSearch.hits().getFirst();
        assertThat(hit.rulebookId()).isEqualTo(dndBook.id());
        assertThat(hit.pageNumber()).isEqualTo(2);
        assertThat(hit.content()).contains("1d6 bludgeoning damage");
        assertThat(hit.score()).isNotNull().isPositive();

        RuleSearchResponse crossBookSearch = rulebookMcpTools.searchRules("grapple", null, null, null, SearchMode.KEYWORD);
        assertThat(crossBookSearch.hits()).hasSize(1);
        assertThat(crossBookSearch.hits().getFirst().rulebookId()).isEqualTo(pfBook.id());
        assertThat(crossBookSearch.hits().getFirst().pageNumber()).isEqualTo(1);

        RulebookTocResponse toc = rulebookMcpTools.getRulebookToc(dndBook.id(), null, null, null, null);
        assertThat(toc.rulebookId()).isEqualTo(dndBook.id());
        assertThat(toc.totalEntries()).isEqualTo(toc.entries().size());
        assertThat(toc.truncated()).isFalse();
        assertThat(toc.entries()).isNotEmpty();

        RuleSectionResponse section = rulebookMcpTools.getRulebookSection(dndBook.id(), hit.sectionId(), true, null, null);
        assertThat(section.rulebookId()).isEqualTo(dndBook.id());
        assertThat(section.totalChunks()).isPositive();
        assertThat(section.returnedChunks()).isPositive();
        assertThat(section.truncated()).isFalse();
        assertThat(section.content()).contains("1d6 bludgeoning damage");

        RuleChunkResponse chunk = rulebookMcpTools.getRuleChunk(dndBook.id(), hit.chunkId(), 1);
        assertThat(chunk.chunkId()).isEqualTo(hit.chunkId());
        assertThat(chunk.content()).contains("1d6 bludgeoning damage");
    }

    @Test
    void toolCallbackProvider_executesRegisteredToolsWithJsonInput() throws IOException {
        RulebookSummary saved = rulebookService.importRulebook(
                "Player Handbook",
                "D&D 5e",
                createSamplePdf(
                        "Combat Basics: Initiative determines turn order.",
                        "Falling Damage: Take 1d6 bludgeoning damage per 10 feet fallen."
                )
        );

        RuleSearchResponse search = rulebookMcpTools.searchRules("falling damage", saved.id(), 0, 5, SearchMode.HYBRID);
        Long sectionId = search.hits().getFirst().sectionId();
        Long chunkId = search.hits().getFirst().chunkId();

        Map<String, ToolCallback> callbacksByName = Arrays.stream(toolCallbackProvider.getToolCallbacks())
                .collect(Collectors.toMap(cb -> cb.getToolDefinition().name(), Function.identity()));

        String listResult = callbacksByName.get("list_rulebooks").call("{}");
        assertThat(listResult)
                .contains("Player Handbook")
                .contains("D&D 5e");

        String searchInput = "{\"query\":\"falling damage\",\"rulebookId\":" + saved.id() + "}";
        String searchResult = callbacksByName.get("search_rules").call(searchInput);
        assertThat(searchResult)
                .contains("falling damage")
                .contains("1d6 bludgeoning damage")
                .contains("Player Handbook");

        String tocInput = "{\"rulebookId\":" + saved.id() + "}";
        String tocResult = callbacksByName.get("get_rulebook_toc").call(tocInput);
        assertThat(tocResult)
                .contains("Player Handbook");

        String sectionInput = "{\"rulebookId\":" + saved.id() + ",\"sectionId\":" + sectionId + "}";
        String sectionResult = callbacksByName.get("get_rulebook_section").call(sectionInput);
        assertThat(sectionResult)
                .contains("Player Handbook")
                .contains("1d6 bludgeoning damage");

        String chunkInput = "{\"rulebookId\":" + saved.id() + ",\"chunkId\":" + chunkId + ",\"context\":1}";
        String chunkResult = callbacksByName.get("get_rule_chunk").call(chunkInput);
        assertThat(chunkResult)
                .contains("1d6 bludgeoning damage");
    }

    private byte[] createSamplePdf(String... pageTexts) throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String pageText : pageTexts) {
                PDPage page = new PDPage();
                document.addPage(page);
                try (PDPageContentStream contentStream = new PDPageContentStream(document, page)) {
                    contentStream.beginText();
                    contentStream.setFont(font, 12);
                    contentStream.newLineAtOffset(50, 700);
                    contentStream.showText(pageText);
                    contentStream.endText();
                }
            }
            document.save(out);
            return out.toByteArray();
        }
    }
}
