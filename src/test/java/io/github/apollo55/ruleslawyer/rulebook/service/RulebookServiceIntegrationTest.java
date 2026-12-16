package io.github.apollo55.ruleslawyer.rulebook.service;

import io.github.apollo55.ruleslawyer.rulebook.dto.RulePageResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class RulebookServiceIntegrationTest {

    @Autowired
    private RulebookService rulebookService;

    @Test
    void importsPdfAndSearchesAndReadsPage() throws IOException {
        byte[] pdfBytes = createSamplePdf(List.of(
                "Chapter 1: Movement and Exploration.",
                "Falling Damage: At the end of a fall, a creature takes 1d6 bludgeoning damage for every 10 feet it fell."
        ));

        RulebookSummary imported = rulebookService.importRulebook("Player's Handbook", "D&D 5e", pdfBytes);
        assertThat(imported.id()).isNotNull();
        assertThat(imported.pageCount()).isEqualTo(2);

        RuleSearchResponse search = rulebookService.searchRules(imported.id(), "falling damage", 0, 5);
        assertThat(search.hasMore()).isFalse();
        assertThat(search.hits()).hasSize(1);
        assertThat(search.hits().getFirst().pageNumber()).isEqualTo(2);
        assertThat(search.hits().getFirst().content()).contains("1d6 bludgeoning damage");

        RulePageResponse page = rulebookService.getPage(imported.id(), 2);
        assertThat(page.pageNumber()).isEqualTo(2);
        assertThat(page.content()).contains("Falling Damage");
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
