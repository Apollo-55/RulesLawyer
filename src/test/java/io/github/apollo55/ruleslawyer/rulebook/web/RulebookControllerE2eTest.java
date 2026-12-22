package io.github.apollo55.ruleslawyer.rulebook.web;

import com.jayway.jsonpath.JsonPath;
import io.github.apollo55.ruleslawyer.AbstractPostgresIntegrationTest;
import io.github.apollo55.ruleslawyer.rulebook.repository.RuleChunkSearchRepository;
import io.github.apollo55.ruleslawyer.rulebook.repository.RulebookRepository;
import io.github.apollo55.ruleslawyer.rulebook.service.MarkdownStorageService;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class RulebookControllerE2eTest extends AbstractPostgresIntegrationTest {

    private static final List<String> REAL_PDF_CANDIDATES = List.of(
            "SRD_CC_v5.2.1.pdf",
            "srd-5.2.1.pdf"
    );

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private RulebookRepository rulebookRepository;

    @Autowired
    private MarkdownStorageService markdownStorageService;

    @Autowired
    private RuleChunkSearchRepository ruleChunkSearchRepository;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
        cleanUpAllRulebooks();
    }

    @AfterEach
    void tearDown() {
        cleanUpAllRulebooks();
    }

    private void cleanUpAllRulebooks() {
        rulebookRepository.findAll().forEach(book -> markdownStorageService.deleteIfExists(book.getMarkdownFile()));
        rulebookRepository.deleteAll();
    }

    @Test
    void fullHttpUploadMarkdownTocSectionChunkSearchAndDeleteFlow() throws Exception {
        long rulebookId = uploadPdf(
                "Sample RPG",
                "BFRPG",
                List.of(
                        "Basic Fantasy RPG: Character Creation and Ability Scores.",
                        "Saving Throws: Characters roll a d20 and must meet or beat their target number to avoid harm."
                )
        );

        String expectedFileName = rulebookId + "-sample-rpg.md";
        Path storedMarkdownFile = Path.of(System.getProperty("java.io.tmpdir"), "ruleslawyer-test-markdown", expectedFileName);
        assertThat(Files.exists(storedMarkdownFile)).isTrue();

        mockMvc.perform(get("/api/rulebooks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].id").value(rulebookId))
                .andExpect(jsonPath("$[0].title").value("Sample RPG"))
                .andExpect(jsonPath("$[0].pageCount").value(2))
                .andExpect(jsonPath("$[0].embeddingModel").value("test:deterministic-384"));

        mockMvc.perform(get("/api/rulebooks/{id}/markdown", rulebookId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/markdown"))
                .andExpect(content().string(containsString("Saving Throws")));

        mockMvc.perform(get("/api/rulebooks/{id}/markdown", rulebookId)
                        .param("download", "true"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(expectedFileName)));

        MvcResult searchResult = mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "Saving Throws")
                        .param("mode", "KEYWORD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.hits", hasSize(1)))
                .andExpect(jsonPath("$.hits[0].pageNumber").value(2))
                .andExpect(jsonPath("$.hits[0].rulebookTitle").value("Sample RPG"))
                .andExpect(jsonPath("$.hits[0].score").isNumber())
                .andReturn();

        Long chunkId = JsonPath.parse(searchResult.getResponse().getContentAsString())
                .read("$.hits[0].chunkId", Long.class);
        Long sectionId = JsonPath.parse(searchResult.getResponse().getContentAsString())
                .read("$.hits[0].sectionId", Long.class);

        mockMvc.perform(get("/api/rulebooks/{id}/sections/{sectionId}", rulebookId, sectionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sectionId").value(sectionId))
                .andExpect(jsonPath("$.content").value(containsString("Saving Throws")));

        mockMvc.perform(get("/api/rulebooks/{id}/chunks/{chunkId}", rulebookId, chunkId)
                        .param("context", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chunkId").value(chunkId))
                .andExpect(jsonPath("$.content").value(containsString("Saving Throws")));

        mockMvc.perform(delete("/api/rulebooks/{id}", rulebookId))
                .andExpect(status().isNoContent());

        assertThat(Files.exists(storedMarkdownFile)).isFalse();

        mockMvc.perform(get("/api/rulebooks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("query", "Saving Throws"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(0)));

        mockMvc.perform(get("/api/rulebooks/{id}/markdown", rulebookId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void listsRulebooksAndFiltersByGameSystem() throws Exception {
        uploadPdf("Core Rules", "D&D 5e", List.of("Advantage and Disadvantage."));
        uploadPdf("Basic Fantasy", "BFRPG", List.of("Armor Class and Attack Rolls."));

        mockMvc.perform(get("/api/rulebooks"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)));

        mockMvc.perform(get("/api/rulebooks")
                        .param("gameSystem", "d&d 5e"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].title").value("Core Rules"));

        mockMvc.perform(get("/api/rulebooks")
                        .param("gameSystem", "Pathfinder"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void searchesAcrossRulebooksWithPagination() throws Exception {
        uploadPdf(
                "Book One",
                "D&D 5e",
                List.of(
                        "Initiative determines the order of turns in combat.",
                        "Rolling Initiative uses a Dexterity check."
                )
        );
        uploadPdf(
                "Book Two",
                "BFRPG",
                List.of("Group Initiative is rolled with a d6 each round.")
        );

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("query", "Initiative")
                        .param("mode", "KEYWORD")
                        .param("page", "0")
                        .param("maxResults", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.hasMore").value(true))
                .andExpect(jsonPath("$.hits", hasSize(2)));

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("query", "Initiative")
                        .param("mode", "KEYWORD")
                        .param("page", "1")
                        .param("maxResults", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.hits", hasSize(1)));
    }

    @Test
    void rejectsInvalidRequestsWithBadRequest() throws Exception {
        uploadPdf("Valid Book", "BFRPG", List.of("Page one content."));

        MockMultipartFile emptyFile = new MockMultipartFile(
                "file",
                "empty.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                new byte[0]
        );

        mockMvc.perform(multipart("/api/rulebooks")
                        .file(emptyFile)
                        .param("title", "Empty Book")
                        .param("gameSystem", "BFRPG"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile nonPdfFile = new MockMultipartFile(
                "file",
                "notes.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                "not a real pdf document".getBytes(StandardCharsets.UTF_8)
        );

        mockMvc.perform(multipart("/api/rulebooks")
                        .file(nonPdfFile)
                        .param("title", "Not A PDF")
                        .param("gameSystem", "BFRPG"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile corruptPdfFile = new MockMultipartFile(
                "file",
                "corrupt.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                "%PDF-1.4\ncorrupt-pdf-payload".getBytes(StandardCharsets.UTF_8)
        );

        mockMvc.perform(multipart("/api/rulebooks")
                        .file(corruptPdfFile)
                        .param("title", "Corrupt Book")
                        .param("gameSystem", "BFRPG"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile validPdfForBlankTitle = new MockMultipartFile(
                "file",
                "valid.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                createSamplePdf(List.of("Some rules text."))
        );

        mockMvc.perform(multipart("/api/rulebooks")
                        .file(validPdfForBlankTitle)
                        .param("title", "   ")
                        .param("gameSystem", "BFRPG"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("query", "   "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile blankMarkdownFile = new MockMultipartFile(
                "file",
                "empty.md",
                "text/markdown",
                "   \n  ".getBytes(StandardCharsets.UTF_8)
        );
        mockMvc.perform(multipart("/api/rulebooks")
                        .file(blankMarkdownFile)
                        .param("title", "Blank MD")
                        .param("gameSystem", "D&D 5e"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile invalidUtf8MarkdownFile = new MockMultipartFile(
                "file",
                "broken.md",
                "text/markdown",
                new byte[]{(byte) 0xFF, (byte) 0xFE, 0x00, 0x01}
        );
        mockMvc.perform(multipart("/api/rulebooks")
                        .file(invalidUtf8MarkdownFile)
                        .param("title", "Broken MD")
                        .param("gameSystem", "D&D 5e"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MockMultipartFile unsupportedFile = new MockMultipartFile(
                "file",
                "cover.png",
                MediaType.IMAGE_PNG_VALUE,
                new byte[]{1, 2, 3, 4}
        );
        mockMvc.perform(multipart("/api/rulebooks")
                        .file(unsupportedFile)
                        .param("title", "Image File")
                        .param("gameSystem", "D&D 5e"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    @Test
    void uploadsMarkdownFileViaMultipartAndRawBodySkippingPdfExtraction() throws Exception {
        String multipartMarkdown = """
                # Combat

                Initiative sets turn order.

                ## Grapple

                Make an Unarmed Strike to grab a creature.
                """;

        MockMultipartFile mdFile = new MockMultipartFile(
                "file",
                "homebrew-combat.md",
                MediaType.APPLICATION_OCTET_STREAM_VALUE,
                multipartMarkdown.getBytes(StandardCharsets.UTF_8)
        );

        MvcResult multipartResult = mockMvc.perform(multipart("/api/rulebooks")
                        .file(mdFile)
                        .param("title", "Homebrew Combat")
                        .param("gameSystem", "D&D 5e"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Homebrew Combat"))
                .andExpect(jsonPath("$.pageCount").value(0))
                .andReturn();

        long multipartId = JsonPath.parse(multipartResult.getResponse().getContentAsString()).read("$.id", Long.class);
        Path storedFile = Path.of(
                System.getProperty("java.io.tmpdir"),
                "ruleslawyer-test-markdown",
                multipartId + "-homebrew-combat.md"
        );
        assertThat(Files.exists(storedFile)).isTrue();

        mockMvc.perform(get("/api/rulebooks/{id}/markdown", multipartId))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Unarmed Strike")));

        MvcResult searchResult = mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(multipartId))
                        .param("query", "Unarmed Strike")
                        .param("mode", "KEYWORD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(1)))
                .andExpect(jsonPath("$.hits[0].sectionPath").value("Combat > Grapple"))
                .andReturn();

        Long sectionId = JsonPath.parse(searchResult.getResponse().getContentAsString())
                .read("$.hits[0].sectionId", Long.class);
        Long chunkId = JsonPath.parse(searchResult.getResponse().getContentAsString())
                .read("$.hits[0].chunkId", Long.class);

        mockMvc.perform(get("/api/rulebooks/{id}/sections/{sectionId}", multipartId, sectionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("Unarmed Strike")));

        mockMvc.perform(get("/api/rulebooks/{id}/chunks/{chunkId}", multipartId, chunkId)
                        .param("context", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.before", hasSize(1)));

        mockMvc.perform(delete("/api/rulebooks/{id}", multipartId))
                .andExpect(status().isNoContent());
        assertThat(Files.exists(storedFile)).isFalse();

        String rawMarkdown = """
                # Magic

                ## Counterspell

                Interrupt a creature casting a spell.
                """;

        MvcResult rawResult = mockMvc.perform(post("/api/rulebooks")
                        .param("title", "Raw Spell Errata")
                        .param("gameSystem", "D&D 5e")
                        .contentType("text/markdown")
                        .content(rawMarkdown))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Raw Spell Errata"))
                .andExpect(jsonPath("$.pageCount").value(0))
                .andReturn();

        long rawId = JsonPath.parse(rawResult.getResponse().getContentAsString()).read("$.id", Long.class);
        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rawId))
                        .param("query", "Counterspell")
                        .param("mode", "KEYWORD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(1)))
                .andExpect(jsonPath("$.hits[0].sectionPath").value("Magic > Counterspell"));
    }

    @Test
    void supportsSearchModesScoreAndReembedEndpoints() throws Exception {
        String markdown = """
                # Combat

                ## Falling Hazard

                A creature takes 1d6 bludgeoning damage for every 10 feet it fell.

                ## Stealth

                Roll Dexterity (Stealth) to hide from enemies.
                """;

        MvcResult uploadResult = mockMvc.perform(post("/api/rulebooks")
                        .param("title", "Search Mode Guide")
                        .param("gameSystem", "D&D 5e")
                        .contentType("text/markdown")
                        .content(markdown))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.embeddingModel").value("test:deterministic-384"))
                .andReturn();

        long rulebookId = JsonPath.parse(uploadResult.getResponse().getContentAsString()).read("$.id", Long.class);

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "1d6 bludgeoning")
                        .param("mode", "KEYWORD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(1)))
                .andExpect(jsonPath("$.hits[0].sectionTitle").value("Falling Hazard"))
                .andExpect(jsonPath("$.hits[0].score").isNumber());

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "Sturzschaden")
                        .param("mode", "SEMANTIC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits").isNotEmpty())
                .andExpect(jsonPath("$.hits[0].sectionTitle").value("Falling Hazard"))
                .andExpect(jsonPath("$.hits[0].score").isNumber());

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "falling damage")
                        .param("mode", "HYBRID"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits").isNotEmpty())
                .andExpect(jsonPath("$.hits[0].sectionTitle").value("Falling Hazard"))
                .andExpect(jsonPath("$.hits[0].score").isNumber());

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("query", "falling")
                        .param("mode", "INVALID"))
                .andExpect(status().isBadRequest());

        ruleChunkSearchRepository.clearEmbeddings(rulebookId);
        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "Sturzschaden")
                        .param("mode", "SEMANTIC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(0)));

        mockMvc.perform(post("/api/rulebooks/{id}/re-embed", rulebookId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rulebookId").value(rulebookId))
                .andExpect(jsonPath("$.embeddingModel").value("test:deterministic-384"))
                .andExpect(jsonPath("$.chunksEmbedded").value(3));

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "Sturzschaden")
                        .param("mode", "SEMANTIC"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits").isNotEmpty())
                .andExpect(jsonPath("$.hits[0].sectionTitle").value("Falling Hazard"));

        mockMvc.perform(post("/api/rulebooks/re-embed"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].rulebookId").value(rulebookId))
                .andExpect(jsonPath("$[0].embeddingModel").value("test:deterministic-384"))
                .andExpect(jsonPath("$[0].chunksEmbedded").value(3));

        mockMvc.perform(post("/api/rulebooks/{id}/re-embed", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void returnsNotFoundForMissingRulebookSectionChunkAndCrossBookMismatch() throws Exception {
        long bookOneId = uploadPdf("Book One", "BFRPG", List.of("First book text."));
        long bookTwoId = uploadPdf("Book Two", "BFRPG", List.of("Second book text."));

        MvcResult bookTwoSearch = mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(bookTwoId))
                        .param("query", "Second book"))
                .andExpect(status().isOk())
                .andReturn();

        Long bookTwoSectionId = JsonPath.parse(bookTwoSearch.getResponse().getContentAsString())
                .read("$.hits[0].sectionId", Long.class);
        Long bookTwoChunkId = JsonPath.parse(bookTwoSearch.getResponse().getContentAsString())
                .read("$.hits[0].chunkId", Long.class);

        mockMvc.perform(get("/api/rulebooks/{id}/markdown", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(get("/api/rulebooks/{id}/toc", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(get("/api/rulebooks/{id}/sections/{sectionId}", bookOneId, 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(get("/api/rulebooks/{id}/chunks/{chunkId}", bookOneId, 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(get("/api/rulebooks/{id}/sections/{sectionId}", bookOneId, bookTwoSectionId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(get("/api/rulebooks/{id}/chunks/{chunkId}", bookOneId, bookTwoChunkId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(delete("/api/rulebooks/{id}", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void extractsHeadingsSectionHierarchyTocAndSupportsIncludeSubsectionsAndChunkContext() throws Exception {
        byte[] pdfBytes = createStructuredSamplePdf();
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "structured-rules.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                pdfBytes
        );

        MvcResult uploadResult = mockMvc.perform(multipart("/api/rulebooks")
                        .file(file)
                        .param("title", "Structured Rules")
                        .param("gameSystem", "D&D 5e"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pageCount").value(2))
                .andReturn();

        long rulebookId = JsonPath.parse(uploadResult.getResponse().getContentAsString()).read("$.id", Long.class);

        MvcResult tocResult = mockMvc.perform(get("/api/rulebooks/{id}/toc", rulebookId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rulebookId").value(rulebookId))
                .andExpect(jsonPath("$.rulebookTitle").value("Structured Rules"))
                .andExpect(jsonPath("$.entries", hasSize(2)))
                .andExpect(jsonPath("$.entries[0].title").value("Combat"))
                .andExpect(jsonPath("$.entries[0].startPage").value(1))
                .andExpect(jsonPath("$.entries[1].title").value("Falling Hazard"))
                .andExpect(jsonPath("$.entries[1].sectionPath").value("Combat > Falling Hazard"))
                .andExpect(jsonPath("$.entries[1].startPage").value(2))
                .andReturn();

        Long combatSectionId = JsonPath.parse(tocResult.getResponse().getContentAsString())
                .read("$.entries[0].sectionId", Long.class);

        mockMvc.perform(get("/api/rulebooks/{id}/sections/{sectionId}", rulebookId, combatSectionId)
                        .param("includeSubsections", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Combat"))
                .andExpect(jsonPath("$.content").value(containsString("Combat")))
                .andExpect(jsonPath("$.content").value(containsString("Falling Hazard")))
                .andExpect(jsonPath("$.content").value(containsString("Bludgeoning damage")));

        mockMvc.perform(get("/api/rulebooks/{id}/sections/{sectionId}", rulebookId, combatSectionId)
                        .param("includeSubsections", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Combat"))
                .andExpect(jsonPath("$.content").value(containsString("See the Falling Hazard section for details.")));

        MvcResult searchResult = mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "Falling Hazard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(2)))
                .andExpect(jsonPath("$.hits[0].pageNumber").value(2))
                .andExpect(jsonPath("$.hits[0].sectionTitle").value("Falling Hazard"))
                .andExpect(jsonPath("$.hits[0].sectionPath").value("Combat > Falling Hazard"))
                .andExpect(jsonPath("$.hits[1].pageNumber").value(1))
                .andReturn();

        Long fallingChunkId = JsonPath.parse(searchResult.getResponse().getContentAsString())
                .read("$.hits[0].chunkId", Long.class);

        mockMvc.perform(get("/api/rulebooks/{id}/chunks/{chunkId}", rulebookId, fallingChunkId)
                        .param("context", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.before", hasSize(1)))
                .andExpect(jsonPath("$.before[0].sectionTitle").value("Combat"))
                .andExpect(jsonPath("$.after", hasSize(0)));
    }

    @Test
    void importsAndSearchesRealSrd521PdfWhenPresent() throws Exception {
        ClassPathResource resource = REAL_PDF_CANDIDATES.stream()
                .map(ClassPathResource::new)
                .filter(ClassPathResource::exists)
                .findFirst()
                .orElse(null);

        Assumptions.assumeTrue(
                resource != null,
                "Place SRD_CC_v5.2.1.pdf (or srd-5.2.1.pdf) in src/test/resources/ to run the real-book E2E test"
        );

        MockMultipartFile file = new MockMultipartFile(
                "file",
                resource.getFilename(),
                MediaType.APPLICATION_PDF_VALUE,
                resource.getContentAsByteArray()
        );

        MvcResult uploadResult = mockMvc.perform(multipart("/api/rulebooks")
                        .file(file)
                        .param("title", "System Reference Document 5.2.1")
                        .param("gameSystem", "D&D 5e (2024)"))
                .andExpect(status().isCreated())
                .andReturn();

        String responseBody = uploadResult.getResponse().getContentAsString();
        long rulebookId = JsonPath.parse(responseBody).read("$.id", Long.class);
        int pageCount = JsonPath.parse(responseBody).read("$.pageCount", Integer.class);
        String embeddingModel = JsonPath.parse(responseBody).read("$.embeddingModel", String.class);
        assertThat(pageCount).isEqualTo(364);
        assertThat(embeddingModel).isEqualTo("test:deterministic-384");

        MvcResult markdownResult = mockMvc.perform(get("/api/rulebooks/{id}/markdown", rulebookId))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/markdown"))
                .andReturn();
        String markdown = markdownResult.getResponse().getContentAsString();
        assertThat(markdown).isNotBlank();
        assertThat(markdown).contains("Falling [Hazard]");

        mockMvc.perform(get("/api/rulebooks/{id}/toc", rulebookId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries").isNotEmpty());

        MvcResult searchResult = mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "1d6 Bludgeoning damage at the end of the fall")
                        .param("mode", "HYBRID")
                        .param("maxResults", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits").isNotEmpty())
                .andExpect(jsonPath("$.hits[0].score").isNumber())
                .andReturn();

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "1d6 Bludgeoning damage")
                        .param("mode", "KEYWORD")
                        .param("maxResults", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits").isNotEmpty())
                .andExpect(jsonPath("$.hits[0].score").isNumber());

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "Sturzschaden")
                        .param("mode", "SEMANTIC")
                        .param("maxResults", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits").isNotEmpty())
                .andExpect(jsonPath("$.hits[0].score").isNumber());

        Long sectionId = JsonPath.parse(searchResult.getResponse().getContentAsString())
                .read("$.hits[0].sectionId", Long.class);
        Long chunkId = JsonPath.parse(searchResult.getResponse().getContentAsString())
                .read("$.hits[0].chunkId", Long.class);

        mockMvc.perform(get("/api/rulebooks/{id}/sections/{sectionId}", rulebookId, sectionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("1d6 Bludgeoning damage")));

        mockMvc.perform(get("/api/rulebooks/{id}/chunks/{chunkId}", rulebookId, chunkId)
                        .param("context", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(containsString("1d6 Bludgeoning damage")));
    }

    @Test
    void supportsLanguageParameterOnUploadValidationAndPatchEndpoint() throws Exception {
        String germanMarkdown = """
                ## Heiltrank

                Ein Heiltrank regeneriert Lebenspunkte und heilt eine Wunde.
                """;

        MvcResult uploadResult = mockMvc.perform(post("/api/rulebooks")
                        .param("title", "Heilkunde")
                        .param("gameSystem", "DSA 4.1")
                        .param("language", "de")
                        .contentType("text/markdown")
                        .content(germanMarkdown))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.language").value("german"))
                .andReturn();

        long germanId = JsonPath.parse(uploadResult.getResponse().getContentAsString()).read("$.id", Long.class);

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(germanId))
                        .param("query", "Heiltränke")
                        .param("mode", "KEYWORD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(1)))
                .andExpect(jsonPath("$.hits[0].sectionTitle").value("Heiltrank"));

        mockMvc.perform(post("/api/rulebooks")
                        .param("title", "Invalid Lang")
                        .param("gameSystem", "D&D 5e")
                        .param("language", "klingon")
                        .contentType("text/markdown")
                        .content("# Intro\n\nSome text."))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));

        MvcResult simpleResult = mockMvc.perform(post("/api/rulebooks")
                        .param("title", "Switchable Book")
                        .param("gameSystem", "DSA 4.1")
                        .param("language", "simple")
                        .contentType("text/markdown")
                        .content(germanMarkdown))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.language").value("simple"))
                .andReturn();

        long simpleId = JsonPath.parse(simpleResult.getResponse().getContentAsString()).read("$.id", Long.class);

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(simpleId))
                        .param("query", "Heiltränke")
                        .param("mode", "KEYWORD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(0)));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/rulebooks/{id}/language", simpleId)
                        .param("language", "german"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(simpleId))
                .andExpect(jsonPath("$.language").value("german"));

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(simpleId))
                        .param("query", "Heiltränke")
                        .param("mode", "KEYWORD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits", hasSize(1)))
                .andExpect(jsonPath("$.hits[0].sectionTitle").value("Heiltrank"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/rulebooks/{id}/language", 999_999L)
                        .param("language", "de"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .patch("/api/rulebooks/{id}/language", simpleId)
                        .param("language", "klingon"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
    }

    private long uploadPdf(String title, String gameSystem, List<String> pages) throws Exception {
        byte[] pdfBytes = createSamplePdf(pages);
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample-rules.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                pdfBytes
        );

        MvcResult uploadResult = mockMvc.perform(multipart("/api/rulebooks")
                        .file(file)
                        .param("title", title)
                        .param("gameSystem", gameSystem))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value(title))
                .andExpect(jsonPath("$.pageCount").value(pages.size()))
                .andReturn();

        return JsonPath.parse(uploadResult.getResponse().getContentAsString()).read("$.id", Long.class);
    }

    private byte[] createStructuredSamplePdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

            PDPage page1 = new PDPage();
            doc.addPage(page1);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page1)) {
                writePdfLine(stream, bold, 18f, 740f, "Combat");
                writePdfLine(stream, regular, 11f, 700f, "See the Falling Hazard section for details.");
            }

            PDPage page2 = new PDPage();
            doc.addPage(page2);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page2)) {
                writePdfLine(stream, bold, 14f, 740f, "Falling Hazard");
                writePdfLine(stream, regular, 11f, 700f, "A creature takes 1d6 Bludgeoning dam-");
                writePdfLine(stream, regular, 11f, 684f, "age for every 10 feet it fell.");
            }

            doc.save(out);
            return out.toByteArray();
        }
    }

    private void writePdfLine(PDPageContentStream stream, PDType1Font font, float size, float y, String text)
            throws IOException {
        stream.beginText();
        stream.setFont(font, size);
        stream.newLineAtOffset(50, y);
        stream.showText(text);
        stream.endText();
    }

    private byte[] createSamplePdf(List<String> pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String text : pages) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(font, 12);
                    stream.newLineAtOffset(50, 700);
                    stream.showText(text);
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
