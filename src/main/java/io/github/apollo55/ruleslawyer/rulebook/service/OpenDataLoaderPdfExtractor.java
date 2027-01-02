package io.github.apollo55.ruleslawyer.rulebook.service;

import jakarta.annotation.PreDestroy;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.opendataloader.pdf.api.Config;
import org.opendataloader.pdf.api.OpenDataLoaderPDF;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * {@link RulebookExtractor} implementation backed by OpenDataLoader PDF.
 *
 * <p>Validates the incoming PDF header and page count via Apache PDFBox before writing
 * the document to a temporary directory and converting it to Markdown with embedded
 * page markers.
 *
 * <p>Calls to {@link OpenDataLoaderPDF#processFile(String, Config)} are serialized across
 * the class to guarantee thread-safe execution.
 */
@Service
public class OpenDataLoaderPdfExtractor implements NamedRulebookExtractor {

    private static final Logger log = LoggerFactory.getLogger(OpenDataLoaderPdfExtractor.class);

    private static final byte[] PDF_HEADER = {'%', 'P', 'D', 'F', '-'};
    private static final int HEADER_SEARCH_LIMIT = 1024;

    /**
     * Markdown page separator template passed to OpenDataLoader; {@code %page-number%}
     * is replaced with the 1-based page number.
     */
    static final String PAGE_MARKER_TEMPLATE = MarkdownExtractorSupport.PAGE_MARKER_TEMPLATE;

    private final PdfExtractorProperties properties;

    /**
     * Creates an extractor using default {@link PdfExtractorProperties}.
     */
    public OpenDataLoaderPdfExtractor() {
        this(new PdfExtractorProperties());
    }

    /**
     * Creates an extractor configured with the supplied {@link PdfExtractorProperties}.
     *
     * @param properties PDF extraction configuration properties
     */
    @Autowired
    public OpenDataLoaderPdfExtractor(PdfExtractorProperties properties) {
        this.properties = properties;
    }

    @Override
    public String extractorId() {
        return PdfExtractorProperties.EXTRACTOR_OPENDATALOADER;
    }

    /**
     * Validates the given PDF bytes and extracts their content as Markdown with page markers.
     *
     * @param pdfBytes The PDF document; must be non-empty and contain a valid
     *                 {@code %PDF-} header within the first 1024 bytes
     * @return the extracted document containing the total page count and Markdown content
     * @throws InvalidPdfException if the input is null/empty, lacks a PDF header, has no pages,
     *                             cannot be parsed, or fails OpenDataLoader conversion
     */
    @Override
    public ExtractedDocument extract(byte[] pdfBytes) {
        return extract(pdfBytes, ExtractionOptions.defaults());
    }

    /**
     * Validates the given PDF bytes and extracts their content as Markdown with page markers,
     * applying any non-null overrides from {@code options}.
     *
     * @param pdfBytes The PDF document; must be non-empty and contain a valid
     *                 {@code %PDF-} header within the first 1024 bytes
     * @param options  optional per-request overrides; {@code null} uses configured defaults
     * @return the extracted document containing the total page count and Markdown content
     * @throws InvalidPdfException      if the input is null/empty, lacks a PDF header, has no pages,
     *                                  cannot be parsed, or fails OpenDataLoader conversion
     * @throws IllegalArgumentException if the effective reading order is unsupported
     */
    @Override
    public ExtractedDocument extract(byte[] pdfBytes, ExtractionOptions options) {
        ExtractionOptions effective = options != null ? options : ExtractionOptions.defaults();
        String readingOrder = properties.resolveReadingOrder(effective.readingOrder());
        boolean useStructTree = properties.resolveUseStructTree(effective.useStructTree());
        boolean includeHeaderFooter = properties.isIncludeHeaderFooter();
        int threads = properties.getThreads();

        int totalPages = validatePdfAndCountPages(pdfBytes);
        log.info("Extracting PDF ({} pages) with OpenDataLoader [readingOrder={}, useStructTree={}, includeHeaderFooter={}, threads={}]",
                totalPages, readingOrder, useStructTree, includeHeaderFooter, threads);

        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("ruleslawyer-odl-");
            Path inputPdf = tempDir.resolve("input.pdf");
            Files.write(inputPdf, pdfBytes);

            Config config = new Config();
            config.setOutputFolder(tempDir.toString());
            config.setGenerateMarkdown(true);
            config.setGenerateJSON(false);
            config.setGenerateHtml(false);
            config.setGeneratePDF(false);
            config.setGenerateText(false);
            config.setGenerateTaggedPDF(false);
            config.setImageOutput(Config.IMAGE_OUTPUT_OFF);
            config.setAddImageToMarkdown(false);
            config.setMarkdownPageSeparator(PAGE_MARKER_TEMPLATE);
            config.setUseStructTree(useStructTree);
            config.setReadingOrder(readingOrder);
            config.setIncludeHeaderFooter(includeHeaderFooter);
            config.setThreads(threads);
            config.normalize();

            // this can cause queues but is necessary. Okay when pdf upload is rare.
            /*Why is synchronized there? (Can you just remove it?)
                No, removing it isn't safe. In opendataloader-pdf-core:2.5.0, although many underlying veraPDF containers use ThreadLocal, OpenDataLoader itself still mutates unsynchronized static fields during processing, for example:
                LevelProcessor.isDocTitleSet (called during normal document extraction)
                TaggedDocumentProcessor.contents, contentsStack, and pagesToProcess
                Static counters/state in AutoTaggingProcessor and HybridDocumentProcessor
                Running two OpenDataLoaderPDF.processFile(...) calls concurrently in the same JVM can race on that shared static state and corrupt output or fail unpredictably.*/
            // To improve this another method for Markdown extraction method is needed.
            synchronized (OpenDataLoaderPdfExtractor.class) {
                OpenDataLoaderPDF.processFile(inputPdf.toString(), config);
            }

            Path outputMarkdown = tempDir.resolve("input.md");
            if (!Files.exists(outputMarkdown)) {
                throw new InvalidPdfException("OpenDataLoader did not produce markdown output");
            }
            String markdown = Files.readString(outputMarkdown, StandardCharsets.UTF_8);
            return new ExtractedDocument(totalPages, markdown);
        } catch (InvalidPdfException e) {
            throw e;
        } catch (IOException e) {
            throw new InvalidPdfException("Failed to extract markdown from PDF document", e);
        } catch (RuntimeException e) {
            throw new InvalidPdfException("Failed to process PDF document with OpenDataLoader", e);
        } finally {
            deleteRecursively(tempDir);
        }
    }

    /**
     * Releases underlying OpenDataLoader resources when the Spring application context shuts down.
     */
    @PreDestroy
    void shutdown() {
        OpenDataLoaderPDF.shutdown();
    }

    /**
     * Validates that the supplied bytes are non-empty, start with a {@code %PDF-} header
     * within the first 1024 bytes, and parse as a PDF containing at least one page.
     *
     * @param pdfBytes raw PDF bytes to validate
     * @return total page count reported by Apache PDFBox
     * @throws InvalidPdfException if validation or parsing fails
     */
    static int validatePdfAndCountPages(byte[] pdfBytes) {
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new InvalidPdfException("PDF content must not be empty");
        }
        if (!hasPdfHeader(pdfBytes)) {
            throw new InvalidPdfException("Invalid PDF file: missing %PDF- header");
        }
        return validateAndCountPages(pdfBytes);
    }

    /// counts PDF pages, pdfs without sites are invalid.
    private static int validateAndCountPages(byte[] pdfBytes) {
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            int totalPages = doc.getNumberOfPages();
            if (totalPages <= 0) {
                throw new InvalidPdfException("Invalid PDF file: document contains no pages");
            }
            return totalPages;
        } catch (InvalidPdfException e) {
            throw e;
        } catch (IOException e) {
            throw new InvalidPdfException("Failed to read or parse PDF document", e);
        }
    }

    /// validates the pdf header.
    private static boolean hasPdfHeader(byte[] bytes) {
        int maxStart = Math.min(bytes.length, HEADER_SEARCH_LIMIT) - PDF_HEADER.length;
        for (int i = 0; i <= maxStart; i++) {
            boolean match = true;
            for (int j = 0; j < PDF_HEADER.length; j++) {
                if (bytes[i + j] != PDF_HEADER[j]) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return true;
            }
        }
        return false;
    }

    private void deleteRecursively(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort cleanup of temp directory
                }
            });
        } catch (IOException ignored) {
            // Best-effort cleanup of temp directory
        }
    }
}
