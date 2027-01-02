package io.github.apollo55.ruleslawyer.rulebook.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfChunkSplitterTest {

    @Test
    void returnsOriginalBytesUntouchedWhenWithinBothLimits() throws IOException {
        byte[] pdfBytes = createMultiPagePdf(3);

        List<PdfChunkSplitter.PdfChunk> chunks =
                PdfChunkSplitter.splitIfNeeded(pdfBytes, 3, pdfBytes.length + 1024L, 10);

        assertThat(chunks).hasSize(1);
        PdfChunkSplitter.PdfChunk chunk = chunks.getFirst();
        assertThat(chunk.startPageOneBased()).isEqualTo(1);
        assertThat(chunk.pageCount()).isEqualTo(3);
        assertThat(chunk.bytes()).isSameAs(pdfBytes);
    }

    @Test
    void splitsByMaxPagesPerChunkAndPreservesPageRanges() throws IOException {
        byte[] pdfBytes = createMultiPagePdf(5);

        List<PdfChunkSplitter.PdfChunk> chunks =
                PdfChunkSplitter.splitIfNeeded(pdfBytes, 5, 0L, 2);

        assertThat(chunks).hasSize(3);
        assertThat(chunks).extracting(PdfChunkSplitter.PdfChunk::startPageOneBased)
                .containsExactly(1, 3, 5);
        assertThat(chunks).extracting(PdfChunkSplitter.PdfChunk::pageCount)
                .containsExactly(2, 2, 1);

        for (PdfChunkSplitter.PdfChunk chunk : chunks) {
            try (PDDocument parsed = Loader.loadPDF(chunk.bytes())) {
                assertThat(parsed.getNumberOfPages()).isEqualTo(chunk.pageCount());
            }
        }
    }

    @Test
    void splitsByMaxChunkBytesAndKeepsEveryChunkWithinLimit() throws IOException {
        byte[] pdfBytes = createVerboseMultiPagePdf(6);
        long singlePageLimit = createVerboseMultiPagePdf(1).length;
        long maxChunkBytes = Math.max(singlePageLimit + 512L, pdfBytes.length / 2);

        List<PdfChunkSplitter.PdfChunk> chunks =
                PdfChunkSplitter.splitIfNeeded(pdfBytes, 6, maxChunkBytes, 0);

        assertThat(chunks.size()).isGreaterThan(1);
        int expectedStart = 1;
        for (PdfChunkSplitter.PdfChunk chunk : chunks) {
            assertThat(chunk.startPageOneBased()).isEqualTo(expectedStart);
            assertThat(chunk.bytes().length).isLessThanOrEqualTo((int) maxChunkBytes);
            try (PDDocument parsed = Loader.loadPDF(chunk.bytes())) {
                assertThat(parsed.getNumberOfPages()).isEqualTo(chunk.pageCount());
            }
            expectedStart += chunk.pageCount();
        }
        assertThat(expectedStart).isEqualTo(7);
    }

    @Test
    void throwsInvalidPdfExceptionWhenSinglePageExceedsMaxChunkBytes() throws IOException {
        byte[] pdfBytes = createMultiPagePdf(1);

        assertThatThrownBy(() -> PdfChunkSplitter.splitIfNeeded(pdfBytes, 1, 10L, 10))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("Single PDF page 1 exceeds max chunk size");
    }

    private byte[] createMultiPagePdf(int pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int i = 1; i <= pages; i++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(font, 12f);
                    stream.newLineAtOffset(50f, 700f);
                    stream.showText("Page " + i + " content.");
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private byte[] createVerboseMultiPagePdf(int pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (int i = 1; i <= pages; i++) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(font, 10f);
                    float y = 760f;
                    for (int line = 1; line <= 45; line++) {
                        stream.newLineAtOffset(line == 1 ? 40f : 0f, line == 1 ? y : -14f);
                        stream.showText("Page " + i + " line " + line + ": rulebook combat initiative magic spellbook "
                                + "armor class saving throw damage " + (i * 1000 + line));
                    }
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
