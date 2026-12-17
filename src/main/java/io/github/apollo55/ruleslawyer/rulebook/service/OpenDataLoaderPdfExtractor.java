package io.github.apollo55.ruleslawyer.rulebook.service;

import jakarta.annotation.PreDestroy;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.opendataloader.pdf.api.Config;
import org.opendataloader.pdf.api.OpenDataLoaderPDF;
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
public class OpenDataLoaderPdfExtractor implements RulebookExtractor {

    private static final byte[] PDF_HEADER = {'%', 'P', 'D', 'F', '-'};
    private static final int HEADER_SEARCH_LIMIT = 1024;

    /**
     * Markdown page separator template passed to OpenDataLoader; {@code %page-number%}
     * is replaced with the 1-based page number.
     */
    static final String PAGE_MARKER_TEMPLATE = "\n\n<!-- page: %page-number% -->\n\n";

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
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new InvalidPdfException("PDF content must not be empty");
        }
        if (!hasPdfHeader(pdfBytes)) {
            throw new InvalidPdfException("Invalid PDF file: missing %PDF- header");
        }

        int totalPages = validateAndCountPages(pdfBytes);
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

    /// counts PDF pages, pdfs without sites are invalid.
    private int validateAndCountPages(byte[] pdfBytes) {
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
    private boolean hasPdfHeader(byte[] bytes) {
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
