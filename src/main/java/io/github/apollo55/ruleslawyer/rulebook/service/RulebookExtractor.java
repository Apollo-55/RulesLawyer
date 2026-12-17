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
     * Result of extracting text from a PDF rulebook.
     *
     * @param totalPages total number of pages detected in the source PDF
     * @param markdown   converted Markdown content, typically annotated with page markers
     */
    record ExtractedDocument(int totalPages, String markdown) {}
}
