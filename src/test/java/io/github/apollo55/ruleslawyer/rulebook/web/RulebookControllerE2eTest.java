package io.github.apollo55.ruleslawyer.rulebook.web;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;
import com.jayway.jsonpath.JsonPath;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Transactional
class RulebookControllerE2eTest {

    private static final List<String> REAL_PDF_CANDIDATES = List.of(
            "SRD_CC_v5.2.1.pdf",
            "srd-5.2.1.pdf"
    );

    @Autowired
    private WebApplicationContext webApplicationContext;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        this.mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).build();
    }

    @Test
    void fullHttpUploadSearchReadAndDeleteFlow() throws Exception {
        byte[] pdfBytes = createSamplePdf(List.of(
                "Basic Fantasy RPG: Character Creation and Ability Scores.",
                "Saving Throws: Characters roll a d20 and must meet or beat their target number to avoid harm."
        ));

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample-rules.pdf",
                MediaType.APPLICATION_PDF_VALUE,
                pdfBytes
        );

        MvcResult uploadResult = mockMvc.perform(multipart("/api/rulebooks")
                        .file(file)
                        .param("title", "Sample RPG")
                        .param("gameSystem", "BFRPG"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Sample RPG"))
                .andExpect(jsonPath("$.pageCount").value(2))
                .andReturn();

        long rulebookId = JsonPath.parse(uploadResult.getResponse().getContentAsString()).read("$.id", Long.class);

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "Saving Throws"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits[0].pageNumber").value(2))
                .andExpect(jsonPath("$.hits[0].rulebookTitle").value("Sample RPG"));

        mockMvc.perform(get("/api/rulebooks/{id}/pages/{page}", rulebookId, 2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageNumber").value(2))
                .andExpect(jsonPath("$.content").value(org.hamcrest.Matchers.containsString("Saving Throws")));

        mockMvc.perform(delete("/api/rulebooks/{id}", rulebookId))
                .andExpect(status().isNoContent());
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
        assertThat(pageCount).isEqualTo(364);

        mockMvc.perform(get("/api/rulebooks/search")
                        .param("rulebookId", String.valueOf(rulebookId))
                        .param("query", "1d6 Bludgeoning damage at the end of the fall")
                        .param("maxResults", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hits").isNotEmpty())
                .andExpect(jsonPath("$.hits[0].pageNumber").value(182));

        mockMvc.perform(get("/api/rulebooks/{id}/pages/{page}", rulebookId, 182))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value(org.hamcrest.Matchers.containsString("Falling [Hazard]")));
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
