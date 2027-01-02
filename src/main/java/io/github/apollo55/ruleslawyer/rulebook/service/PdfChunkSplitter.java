package io.github.apollo55.ruleslawyer.rulebook.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.multipdf.Splitter;
import org.apache.pdfbox.pdmodel.PDDocument;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits large PDFs into smaller sub-documents using Apache PDFBox so cloud OCR providers
 * with file-size or page-count limits can process oversized rulebooks seamlessly.
 *
 * <p>When a document already fits within both configured limits, the original byte array is
 * returned untouched with zero re-serialization overhead.
 */
final class PdfChunkSplitter {

    private PdfChunkSplitter() {}

    /**
     * A contiguous slice of a source PDF document.
     *
     * @param startPageOneBased 1-based page number of the first page in this chunk relative to the source PDF
     * @param pageCount         number of pages contained in this chunk
     * @param bytes             raw PDF bytes for this chunk
     */
    record PdfChunk(int startPageOneBased, int pageCount, byte[] bytes) {}

    /**
     * Splits {@code pdfBytes} into sequential chunks satisfying {@code maxChunkBytes} and
     * {@code maxPagesPerChunk}. Non-positive limits disable the respective constraint.
     *
     * @param pdfBytes         validated raw PDF bytes
     * @param totalPages       total page count of {@code pdfBytes}
     * @param maxChunkBytes    maximum byte size per chunk, or {@code <= 0} for no byte limit
     * @param maxPagesPerChunk maximum page count per chunk, or {@code <= 0} for no page limit
     * @return ordered list of PDF chunks covering pages {@code 1..totalPages}
     * @throws InvalidPdfException if splitting fails or a single page exceeds {@code maxChunkBytes}
     */
    static List<PdfChunk> splitIfNeeded(byte[] pdfBytes, int totalPages, long maxChunkBytes, int maxPagesPerChunk) {
        boolean exceedsBytes = maxChunkBytes > 0 && pdfBytes.length > maxChunkBytes;
        boolean exceedsPages = maxPagesPerChunk > 0 && totalPages > maxPagesPerChunk;
        if (!exceedsBytes && !exceedsPages) {
            return List.of(new PdfChunk(1, totalPages, pdfBytes));
        }

        List<PdfChunk> chunks = new ArrayList<>();
        try (PDDocument source = Loader.loadPDF(pdfBytes)) {
            int startPage = 1;
            while (startPage <= totalPages) {
                int remaining = totalPages - startPage + 1;
                int chunkPageCount = remaining;
                if (maxPagesPerChunk > 0) {
                    chunkPageCount = Math.min(chunkPageCount, maxPagesPerChunk);
                }
                if (exceedsBytes) {
                    int proportionalEstimate = Math.max(
                            1,
                            (int) Math.floor((double) totalPages * maxChunkBytes / pdfBytes.length * 0.9)
                    );
                    chunkPageCount = Math.min(chunkPageCount, proportionalEstimate);
                }

                while (true) {
                    byte[] chunkBytes = extractPageRange(source, startPage, chunkPageCount);
                    if (maxChunkBytes > 0 && chunkBytes.length > maxChunkBytes) {
                        if (chunkPageCount > 1) {
                            chunkPageCount = Math.max(1, chunkPageCount / 2);
                            continue;
                        }
                        throw new InvalidPdfException(
                                "Single PDF page " + startPage + " exceeds max chunk size of "
                                        + maxChunkBytes + " bytes (got " + chunkBytes.length + " bytes)"
                        );
                    }
                    chunks.add(new PdfChunk(startPage, chunkPageCount, chunkBytes));
                    startPage += chunkPageCount;
                    break;
                }
            }
            return chunks;
        } catch (InvalidPdfException e) {
            throw e;
        } catch (IOException e) {
            throw new InvalidPdfException("Failed to split PDF document into chunks", e);
        }
    }

    private static byte[] extractPageRange(PDDocument source, int startPageOneBased, int pageCount)
            throws IOException {
        Splitter splitter = new Splitter();
        splitter.setStartPage(startPageOneBased);
        splitter.setEndPage(startPageOneBased + pageCount - 1);
        splitter.setSplitAtPage(pageCount);

        List<PDDocument> splitDocs = splitter.split(source);
        try {
            if (splitDocs.size() != 1) {
                throw new InvalidPdfException(
                        "Expected 1 split PDF document for pages " + startPageOneBased
                                + "-" + (startPageOneBased + pageCount - 1)
                                + ", got " + splitDocs.size()
                );
            }
            try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                splitDocs.getFirst().save(out);
                return out.toByteArray();
            }
        } finally {
            for (PDDocument doc : splitDocs) {
                try {
                    doc.close();
                } catch (IOException ignored) {
                    // Best-effort close of split document
                }
            }
        }
    }
}
