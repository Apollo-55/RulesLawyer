package io.github.apollo55.ruleslawyer.rulebook.service;

/**
 * Strategy interface for extracting page counts and Markdown content from raw PDF documents.
 */
public interface RulebookExtractor {

    /**
     * Validates the supplied PDF bytes and converts the document into Markdown.
     *
     * @param pdfBytes raw PDF document bytes
     * @return extracted document containing the total page count and Markdown text
     * @throws InvalidPdfException if the bytes are empty, invalid, or cannot be converted
     */
    ExtractedDocument extract(byte[] pdfBytes);

    /**
     * Validates the supplied PDF bytes and converts the document into Markdown using
     * optional per-request extraction overrides.
     *
     * @param pdfBytes raw PDF document bytes
     * @param options  optional per-request extraction options; {@code null} uses defaults
     * @return extracted document containing the total page count and Markdown text
     * @throws InvalidPdfException      if the bytes are empty, invalid, or cannot be converted
     * @throws IllegalArgumentException if any option value is unsupported
     */
    default ExtractedDocument extract(byte[] pdfBytes, ExtractionOptions options) {
        return extract(pdfBytes);
    }

    /**
     * Optional per-request overrides applied during PDF extraction. Any {@code null}
     * (or blank string) field falls back to the configured {@link PdfExtractorProperties} value.
     *
     * @param extractor     optional extractor backend override ({@code opendataloader} or {@code docling})
     * @param readingOrder  optional OpenDataLoader reading order override ({@code xycut} or {@code off})
     * @param useStructTree optional OpenDataLoader structure-tree override
     */
    record ExtractionOptions(String extractor, String readingOrder, Boolean useStructTree) {

        /**
         * Returns an options instance with no overrides so configured defaults apply.
         *
         * @return default extraction options
         */
        public static ExtractionOptions defaults() {
            return new ExtractionOptions(null, null, null);
        }
    }

    /**
     * Result of extracting text from a PDF rulebook.
     *
     * @param totalPages total number of pages detected in the source PDF
     * @param markdown   converted Markdown content, typically annotated with page markers
     */
    record ExtractedDocument(int totalPages, String markdown) {}
}
