package io.github.apollo55.ruleslawyer.rulebook.service;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OpenDataLoaderPdfExtractorTest {

    private final OpenDataLoaderPdfExtractor extractor = new OpenDataLoaderPdfExtractor();

    @Test
    void extractsMarkdownWithPageMarkersFromStyledMultiPagePdf() throws IOException {
        byte[] pdfBytes = createStyledPdf();

        RulebookExtractor.ExtractedDocument doc = extractor.extract(pdfBytes);

        assertThat(doc.totalPages()).isEqualTo(2);
        assertThat(doc.markdown())
                .contains("<!-- page: 1 -->")
                .contains("<!-- page: 2 -->")
                .contains("Combat Rules")
                .contains("Initiative determines turn order.")
                .contains("Falling Hazard")
                .contains("A creature takes 1d6 Bludgeoning damage per 10 feet.");
    }

    @Test
    void throwsInvalidPdfExceptionForEmptyNonPdfAndCorruptBytes() {
        assertThatThrownBy(() -> extractor.extract(new byte[0]))
                .isInstanceOf(InvalidPdfException.class);

        assertThatThrownBy(() -> extractor.extract("not a pdf".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(InvalidPdfException.class);

        assertThatThrownBy(() -> extractor.extract("%PDF-1.4\nbroken".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(InvalidPdfException.class);
    }

    @Test
    void extractsTwoColumnPdfWithReadingOrderOff() throws IOException {
        byte[] pdfBytes = createTwoColumnPdf();

        RulebookExtractor.ExtractedDocument doc = extractor.extract(
                pdfBytes, new RulebookExtractor.ExtractionOptions(null, "off", null));

        assertThat(doc.totalPages()).isEqualTo(1);
        assertThat(doc.markdown())
                .contains("<!-- page: 1 -->")
                .contains("Left Column Alpha")
                .contains("Left Column Beta")
                .contains("Right Column Gamma")
                .contains("Right Column Delta");
    }

    @Test
    void extractsUntaggedPdfWithUseStructTreeEnabled() throws IOException {
        byte[] pdfBytes = createStyledPdf();

        RulebookExtractor.ExtractedDocument doc = extractor.extract(
                pdfBytes, new RulebookExtractor.ExtractionOptions(null, "xycut", true));

        assertThat(doc.totalPages()).isEqualTo(2);
        assertThat(doc.markdown())
                .contains("<!-- page: 1 -->")
                .contains("<!-- page: 2 -->")
                .contains("Combat Rules")
                .contains("Falling Hazard");
    }

    @Test
    void throwsIllegalArgumentExceptionForInvalidReadingOrder() throws IOException {
        byte[] pdfBytes = createStyledPdf();

        assertThatThrownBy(() -> extractor.extract(
                pdfBytes, new RulebookExtractor.ExtractionOptions(null, "bogus", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bogus");
    }

    private byte[] createTwoColumnPdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDPage page = new PDPage();
            doc.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                writeLine(stream, regular, 11f, 50f, 740f, "Left Column Alpha");
                writeLine(stream, regular, 11f, 50f, 720f, "Left Column Beta");
                writeLine(stream, regular, 11f, 320f, 740f, "Right Column Gamma");
                writeLine(stream, regular, 11f, 320f, 720f, "Right Column Delta");
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private byte[] createStyledPdf() throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

            PDPage page1 = new PDPage();
            doc.addPage(page1);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page1)) {
                writeLine(stream, bold, 18f, 50f, 740f, "Combat Rules");
                writeLine(stream, regular, 11f, 50f, 700f, "Initiative determines turn order.");
                writeLine(stream, regular, 11f, 50f, 684f, "Roll a d20 and add Dexterity.");
            }

            PDPage page2 = new PDPage();
            doc.addPage(page2);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page2)) {
                writeLine(stream, bold, 14f, 50f, 740f, "Falling Hazard");
                writeLine(stream, regular, 11f, 50f, 700f, "A creature takes 1d6 Bludgeoning damage per 10 feet.");
            }

            doc.save(out);
            return out.toByteArray();
        }
    }

    private void writeLine(PDPageContentStream stream, PDType1Font font, float size, float x, float y, String text)
            throws IOException {
        stream.beginText();
        stream.setFont(font, size);
        stream.newLineAtOffset(x, y);
        stream.showText(text);
        stream.endText();
    }
}
