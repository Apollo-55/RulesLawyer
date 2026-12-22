package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

/**
 * Primary {@link RulebookExtractor} that routes PDF conversion requests to either
 * {@link OpenDataLoaderPdfExtractor} or {@link DoclingRulebookExtractor} based on
 * per-request {@link ExtractionOptions} or configured {@link PdfExtractorProperties}.
 */
@Primary
@Service
public class DelegatingRulebookExtractor implements RulebookExtractor {

    private final PdfExtractorProperties properties;
    private final OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor;
    private final DoclingRulebookExtractor doclingRulebookExtractor;

    /**
     * Creates a delegating extractor backed by OpenDataLoader and Docling-Serve extractors.
     *
     * @param properties                 PDF extraction configuration properties
     * @param openDataLoaderPdfExtractor embedded OpenDataLoader extractor
     * @param doclingRulebookExtractor   external Docling-Serve extractor
     */
    public DelegatingRulebookExtractor(
            PdfExtractorProperties properties,
            OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor,
            DoclingRulebookExtractor doclingRulebookExtractor) {
        this.properties = properties;
        this.openDataLoaderPdfExtractor = openDataLoaderPdfExtractor;
        this.doclingRulebookExtractor = doclingRulebookExtractor;
    }

    /**
     * Routes extraction using the default configured extractor backend.
     *
     * @param pdfBytes raw PDF document bytes
     * @return extracted document containing the total page count and Markdown content
     * @throws InvalidPdfException      if the PDF is empty, invalid, or fails extraction
     * @throws IllegalArgumentException if the configured extractor name is unsupported
     */
    @Override
    public ExtractedDocument extract(byte[] pdfBytes) {
        return extract(pdfBytes, ExtractionOptions.defaults());
    }

    /**
     * Routes extraction to the effective backend resolved from {@code options.extractor()}
     * or {@link PdfExtractorProperties#getExtractor()}.
     *
     * @param pdfBytes raw PDF document bytes
     * @param options  optional per-request overrides; {@code null} uses configured defaults
     * @return extracted document containing the total page count and Markdown content
     * @throws InvalidPdfException      if the PDF is empty, invalid, or fails extraction
     * @throws IllegalArgumentException if the effective extractor name is unsupported
     */
    @Override
    public ExtractedDocument extract(byte[] pdfBytes, ExtractionOptions options) {
        ExtractionOptions effective = options != null ? options : ExtractionOptions.defaults();
        String extractorName = properties.resolveExtractor(effective.extractor());
        if (PdfExtractorProperties.EXTRACTOR_DOCLING.equals(extractorName)) {
            return doclingRulebookExtractor.extract(pdfBytes, effective);
        }
        return openDataLoaderPdfExtractor.extract(pdfBytes, effective);
    }
}
