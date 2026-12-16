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

@Service
public class OpenDataLoaderPdfExtractor implements RulebookExtractor {

    private static final byte[] PDF_HEADER = {'%', 'P', 'D', 'F', '-'};
    private static final int HEADER_SEARCH_LIMIT = 1024;
    static final String PAGE_MARKER_TEMPLATE = "\n\n<!-- page: %page-number% -->\n\n";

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

    @PreDestroy
    void shutdown() {
        OpenDataLoaderPDF.shutdown();
    }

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
            walk.sorted(Comparator.reverseOrder())
                    .forEach(path -> {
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
