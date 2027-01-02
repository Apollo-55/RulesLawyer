package io.github.apollo55.ruleslawyer.rulebook.service;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MistralOcrRulebookExtractorTest {

    private static final String TEST_API_KEY = "sk-test-mistral-secret-987654";

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void uploadsRunsOcrSortsPagesInlinesTablesStripsLocalImagesAndDeletesRemoteFile() throws IOException {
        AtomicReference<String> uploadAuth = new AtomicReference<>();
        AtomicReference<String> uploadBody = new AtomicReference<>();
        AtomicReference<String> ocrAuth = new AtomicReference<>();
        AtomicReference<String> ocrBody = new AtomicReference<>();
        List<String> deletedPaths = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<String> deleteAuth = new AtomicReference<>();

        String ocrResponseJson = """
                {
                  "pages": [
                    {
                      "index": 1,
                      "markdown": "## Falling Hazard\\n\\n![img-0.jpeg](img-0.jpeg)\\n\\n\\n\\nTake 1d6 damage.\\n\\n[tbl-0.md](tbl-0.md)",
                      "tables": [
                        {
                          "id": "tbl-0.md",
                          "content": "| Height | Damage |\\n| --- | --- |\\n| 10 ft | 1d6 |"
                        }
                      ]
                    },
                    {
                      "index": 0,
                      "markdown": "# Combat\\t  Rules\\n\\nInitiative order.\\n\\n```md\\n![keep.png](keep.png)\\n```",
                      "tables": []
                    }
                  ]
                }
                """;

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/files", exchange -> {
            String method = exchange.getRequestMethod();
            if ("POST".equals(method)) {
                uploadAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                uploadBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                writeJson(exchange, 200, "{\"id\":\"file-abc-123\"}");
            } else if ("DELETE".equals(method)) {
                deleteAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                deletedPaths.add(exchange.getRequestURI().getPath());
                writeJson(exchange, 200, "{\"id\":\"file-abc-123\",\"deleted\":true}");
            } else {
                writeJson(exchange, 405, "{}");
            }
        });
        server.createContext("/v1/ocr", exchange -> {
            ocrAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            ocrBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            writeJson(exchange, 200, ocrResponseJson);
        });
        server.start();

        PdfExtractorProperties properties = baseProperties(serverUrl());
        MistralOcrRulebookExtractor extractor =
                new MistralOcrRulebookExtractor(properties, new OpenDataLoaderPdfExtractor(), ms -> {});

        RulebookExtractor.ExtractedDocument doc = extractor.extract(createPdf(2));

        assertThat(uploadAuth.get()).isEqualTo("Bearer " + TEST_API_KEY);
        assertThat(uploadBody.get())
                .contains("name=\"purpose\"")
                .contains("ocr")
                .contains("name=\"file\"")
                .contains("filename=\"input.pdf\"");

        assertThat(ocrAuth.get()).isEqualTo("Bearer " + TEST_API_KEY);
        assertThat(ocrBody.get())
                .contains("\"model\":\"mistral-ocr-latest\"")
                .contains("\"type\":\"file\"")
                .contains("\"file_id\":\"file-abc-123\"")
                .contains("\"include_image_base64\":false");

        assertThat(deleteAuth.get()).isEqualTo("Bearer " + TEST_API_KEY);
        assertThat(deletedPaths).containsExactly("/v1/files/file-abc-123");

        assertThat(doc.totalPages()).isEqualTo(2);
        assertThat(doc.markdown())
                .startsWith("\n\n<!-- page: 1 -->\n\n# Combat Rules")
                .contains("![keep.png](keep.png)")
                .contains("\n\n<!-- page: 2 -->\n\n## Falling Hazard")
                .contains("Take 1d6 damage.")
                .contains("| Height | Damage |")
                .doesNotContain("![img-0.jpeg](img-0.jpeg)")
                .doesNotContain("[tbl-0.md](tbl-0.md)");
    }

    @Test
    void splitsMultiPagePdfIntoChunksAndMaintainsContinuousGlobalPageMarkers() throws IOException {
        AtomicInteger uploadCounter = new AtomicInteger();
        List<String> deletedPaths = Collections.synchronizedList(new ArrayList<>());

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/files", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                exchange.getRequestBody().readAllBytes();
                int idx = uploadCounter.incrementAndGet();
                writeJson(exchange, 200, "{\"id\":\"chunk-" + idx + "\"}");
            } else if ("DELETE".equals(exchange.getRequestMethod())) {
                deletedPaths.add(exchange.getRequestURI().getPath());
                writeJson(exchange, 200, "{\"deleted\":true}");
            }
        });
        server.createContext("/v1/ocr", exchange -> {
            String req = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String label = req.contains("chunk-1") ? "First Chunk Page" : "Second Chunk Page";
            writeJson(exchange, 200, "{\"pages\":[{\"index\":0,\"markdown\":\"# " + label + "\"}]}");
        });
        server.start();

        PdfExtractorProperties properties = baseProperties(serverUrl());
        properties.getMistral().setMaxPagesPerChunk(1);
        MistralOcrRulebookExtractor extractor =
                new MistralOcrRulebookExtractor(properties, new OpenDataLoaderPdfExtractor(), ms -> {});

        RulebookExtractor.ExtractedDocument doc = extractor.extract(createPdf(2));

        assertThat(uploadCounter.get()).isEqualTo(2);
        assertThat(deletedPaths).containsExactly("/v1/files/chunk-1", "/v1/files/chunk-2");
        assertThat(doc.totalPages()).isEqualTo(2);
        assertThat(doc.markdown())
                .isEqualTo("\n\n<!-- page: 1 -->\n\n# First Chunk Page\n\n<!-- page: 2 -->\n\n# Second Chunk Page");
    }

    @Test
    void deletesRemoteFileEvenWhenOcrRequestFails() throws IOException {
        List<String> deletedPaths = Collections.synchronizedList(new ArrayList<>());

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/files", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                exchange.getRequestBody().readAllBytes();
                writeJson(exchange, 200, "{\"id\":\"file-cleanup-1\"}");
            } else if ("DELETE".equals(exchange.getRequestMethod())) {
                deletedPaths.add(exchange.getRequestURI().getPath());
                writeJson(exchange, 200, "{\"deleted\":true}");
            }
        });
        server.createContext("/v1/ocr", exchange -> {
            exchange.getRequestBody().readAllBytes();
            writeJson(exchange, 500, "{\"message\":\"server failure\"}");
        });
        server.start();

        PdfExtractorProperties properties = baseProperties(serverUrl());
        properties.getMistral().setFallbackToOpenDataLoader(false);
        MistralOcrRulebookExtractor extractor =
                new MistralOcrRulebookExtractor(properties, new OpenDataLoaderPdfExtractor(), ms -> {});

        byte[] pdf = createPdf(1);
        assertThatThrownBy(() -> extractor.extract(pdf))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("Mistral OCR")
                .hasMessageContaining("500");

        assertThat(deletedPaths).containsExactly("/v1/files/file-cleanup-1");
    }

    @Test
    void retriesOnHttp429WithRetryAfterAndHttp503BeforeSucceeding() throws IOException {
        AtomicInteger ocrAttempts = new AtomicInteger();
        List<Long> sleeps = Collections.synchronizedList(new ArrayList<>());

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/files", exchange -> {
            if ("POST".equals(exchange.getRequestMethod())) {
                exchange.getRequestBody().readAllBytes();
                writeJson(exchange, 200, "{\"id\":\"file-retry-1\"}");
            } else if ("DELETE".equals(exchange.getRequestMethod())) {
                writeJson(exchange, 200, "{\"deleted\":true}");
            }
        });
        server.createContext("/v1/ocr", exchange -> {
            exchange.getRequestBody().readAllBytes();
            int attempt = ocrAttempts.incrementAndGet();
            if (attempt == 1) {
                exchange.getResponseHeaders().set("Retry-After", "2");
                writeJson(exchange, 429, "{\"message\":\"rate limited\"}");
            } else if (attempt == 2) {
                writeJson(exchange, 503, "{\"message\":\"temporarily unavailable\"}");
            } else {
                writeJson(exchange, 200, "{\"pages\":[{\"index\":0,\"markdown\":\"Recovered text\"}]}");
            }
        });
        server.start();

        PdfExtractorProperties properties = baseProperties(serverUrl());
        properties.getCloud().setMaxRetries(3);
        properties.getCloud().setInitialRetryDelayMs(100L);
        properties.getCloud().setMaxRetryDelayMs(5000L);
        MistralOcrRulebookExtractor extractor =
                new MistralOcrRulebookExtractor(properties, new OpenDataLoaderPdfExtractor(), sleeps::add);

        RulebookExtractor.ExtractedDocument doc = extractor.extract(createPdf(1));

        assertThat(ocrAttempts.get()).isEqualTo(3);
        assertThat(sleeps).containsExactly(2000L, 200L);
        assertThat(doc.markdown()).isEqualTo("\n\n<!-- page: 1 -->\n\nRecovered text");
    }

    @Test
    void doesNotRetryOnHttp401AndRedactsApiKeyFromErrors() throws IOException {
        AtomicInteger uploadAttempts = new AtomicInteger();

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/files", exchange -> {
            uploadAttempts.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            writeJson(exchange, 401, "{\"error\":\"invalid key " + TEST_API_KEY + "\"}");
        });
        server.start();

        PdfExtractorProperties properties = baseProperties(serverUrl());
        MistralOcrRulebookExtractor extractor =
                new MistralOcrRulebookExtractor(properties, new OpenDataLoaderPdfExtractor(), ms -> {});

        byte[] pdf = createPdf(1);
        assertThatThrownBy(() -> extractor.extract(pdf))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("401")
                .hasMessageNotContaining(TEST_API_KEY);

        assertThat(uploadAttempts.get()).isEqualTo(1);
    }

    @Test
    void failsFastOnMissingOrDisabledApiKeyEvenWhenFallbackIsEnabled() throws IOException {
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.getMistral().setApiKey("disabled");
        properties.getMistral().setFallbackToOpenDataLoader(true);

        MistralOcrRulebookExtractor extractor =
                new MistralOcrRulebookExtractor(properties, new OpenDataLoaderPdfExtractor(), ms -> {});

        byte[] pdf = createPdf(1);
        assertThatThrownBy(extractor::validateConfiguration)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MISTRAL_API_KEY");
        assertThatThrownBy(() -> extractor.extract(pdf))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MISTRAL_API_KEY");
    }

    @Test
    void fallsBackToOpenDataLoaderOnlyWhenExplicitlyEnabled() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/files", exchange -> {
            exchange.getRequestBody().readAllBytes();
            writeJson(exchange, 500, "{\"message\":\"boom\"}");
        });
        server.start();

        byte[] pdf = createPdf(1);
        PdfExtractorProperties properties = baseProperties(serverUrl());
        properties.getMistral().setFallbackToOpenDataLoader(false);
        MistralOcrRulebookExtractor strict =
                new MistralOcrRulebookExtractor(properties, new OpenDataLoaderPdfExtractor(), ms -> {});
        assertThatThrownBy(() -> strict.extract(pdf))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("Mistral OCR");

        properties.getMistral().setFallbackToOpenDataLoader(true);
        MistralOcrRulebookExtractor fallback =
                new MistralOcrRulebookExtractor(properties, new OpenDataLoaderPdfExtractor(), ms -> {});
        RulebookExtractor.ExtractedDocument doc = fallback.extract(pdf);
        assertThat(doc.totalPages()).isEqualTo(1);
        assertThat(doc.markdown()).contains("<!-- page: 1 -->").contains("Combat Rules");
    }

    private PdfExtractorProperties baseProperties(String baseUrl) {
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.getMistral().setApiKey(TEST_API_KEY);
        properties.getMistral().setBaseUrl(baseUrl);
        properties.getMistral().setModel("mistral-ocr-latest");
        properties.getMistral().setTimeoutSeconds(10);
        properties.getMistral().setDeleteUploadedFile(true);
        properties.getMistral().setFallbackToOpenDataLoader(false);
        properties.getCloud().setMaxRetries(0);
        return properties;
    }

    private String serverUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void writeJson(HttpExchange exchange, int statusCode, String jsonBody) throws IOException {
        byte[] respBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(statusCode, respBytes.length);
        exchange.getResponseBody().write(respBytes);
        exchange.close();
    }

    private byte[] createPdf(int pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

            PDPage page1 = new PDPage();
            doc.addPage(page1);
            try (PDPageContentStream stream = new PDPageContentStream(doc, page1)) {
                writeLine(stream, bold, 16f, 50f, 740f, "Combat Rules");
                writeLine(stream, regular, 11f, 50f, 700f, "Initiative determines turn order.");
            }
            if (pages >= 2) {
                PDPage page2 = new PDPage();
                doc.addPage(page2);
                try (PDPageContentStream stream = new PDPageContentStream(doc, page2)) {
                    writeLine(stream, bold, 14f, 50f, 740f, "Falling Hazard");
                    writeLine(stream, regular, 11f, 50f, 700f, "A creature takes 1d6 Bludgeoning damage.");
                }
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
