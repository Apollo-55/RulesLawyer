package io.github.apollo55.ruleslawyer.rulebook.service;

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
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DoclingRulebookExtractorTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void convertsDoclingMarkdownViaAsyncPollingAndReplacesPageBreakPlaceholdersSequentially() throws IOException {
        AtomicReference<String> submitPath = new AtomicReference<>();
        AtomicReference<String> submitBody = new AtomicReference<>();
        AtomicReference<String> pollPathAndQuery = new AtomicReference<>();
        AtomicInteger pollCount = new AtomicInteger();
        AtomicReference<String> resultPath = new AtomicReference<>();

        String placeholder = "<!-- ruleslawyer-page-break -->";
        String resultJson = """
                {
                  "status": "success",
                  "document": {
                    "md_content": "# Combat Rules\\n\\nPage one text.%s## Falling Hazard\\n\\nPage two text."
                  }
                }
                """.formatted(placeholder);

        String baseUrl = startAsyncMockServer(
                "task-123",
                List.of("pending", "started", "success"),
                null,
                200,
                resultJson,
                submitPath,
                submitBody,
                pollPathAndQuery,
                pollCount,
                resultPath);

        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setDoclingUrl(baseUrl);
        properties.setDoclingTimeoutSeconds(10);
        properties.setDoclingFallbackToOpenDataLoader(false);
        properties.setDoclingDoOcr(true);

        DoclingRulebookExtractor extractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());
        RulebookExtractor.ExtractedDocument doc = extractor.extract(createPdf(2));

        assertThat(submitPath.get()).isEqualTo("/v1/convert/file/async");
        assertThat(submitBody.get())
                .contains("name=\"files\"")
                .contains("filename=\"input.pdf\"")
                .contains("name=\"to_formats\"")
                .contains("md")
                .contains("name=\"do_ocr\"")
                .contains("true")
                .contains("name=\"md_page_break_placeholder\"")
                .contains(placeholder);

        assertThat(pollCount.get()).isEqualTo(3);
        assertThat(pollPathAndQuery.get()).startsWith("/v1/status/poll/task-123?wait=");
        assertThat(resultPath.get()).isEqualTo("/v1/result/task-123");

        assertThat(doc.totalPages()).isEqualTo(2);
        assertThat(doc.markdown())
                .startsWith("\n\n<!-- page: 1 -->\n\n")
                .contains("# Combat Rules")
                .contains("\n\n<!-- page: 2 -->\n\n## Falling Hazard")
                .doesNotContain(placeholder);
    }

    @Test
    void prependsPageOneMarkerEvenWhenDoclingReturnsSinglePageWithoutPlaceholders() throws IOException {
        String resultJson = """
                {
                  "status": "success",
                  "document": {
                    "md_content": "# Single Page\\n\\nHello table."
                  }
                }
                """;
        String baseUrl = startAsyncMockServer(
                "task-1", List.of("success"), null, 200, resultJson,
                null, null, null, null, null);
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setDoclingUrl(baseUrl + "/");
        properties.setDoclingTimeoutSeconds(5);
        properties.setDoclingFallbackToOpenDataLoader(false);

        DoclingRulebookExtractor extractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());
        RulebookExtractor.ExtractedDocument doc = extractor.extract(createPdf(1));

        assertThat(doc.totalPages()).isEqualTo(1);
        assertThat(doc.markdown()).isEqualTo("\n\n<!-- page: 1 -->\n\n# Single Page\n\nHello table.");
    }

    @Test
    void fallsBackToOpenDataLoaderWhenDoclingSubmitReturnsHttp500() throws IOException {
        String baseUrl = startFixedMockServer(500, "{\"detail\":\"boom\"}");
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setDoclingUrl(baseUrl);
        properties.setDoclingTimeoutSeconds(5);
        properties.setDoclingFallbackToOpenDataLoader(true);

        DoclingRulebookExtractor extractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());
        RulebookExtractor.ExtractedDocument doc = extractor.extract(createPdf(2));

        assertThat(doc.totalPages()).isEqualTo(2);
        assertThat(doc.markdown())
                .contains("<!-- page: 1 -->")
                .contains("Combat Rules")
                .contains("<!-- page: 2 -->")
                .contains("Falling Hazard");
    }

    @Test
    void fallsBackToOpenDataLoaderWhenDoclingIsUnreachable() throws IOException {
        int unusedPort = findUnusedPort();
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setDoclingUrl("http://127.0.0.1:" + unusedPort);
        properties.setDoclingTimeoutSeconds(2);
        properties.setDoclingFallbackToOpenDataLoader(true);

        DoclingRulebookExtractor extractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());
        RulebookExtractor.ExtractedDocument doc = extractor.extract(createPdf(1));

        assertThat(doc.totalPages()).isEqualTo(1);
        assertThat(doc.markdown())
                .contains("<!-- page: 1 -->")
                .contains("Combat Rules");
    }

    @Test
    void throwsInvalidPdfExceptionWhenDoclingSubmitFailsAndFallbackIsDisabled() throws IOException {
        byte[] pdfBytes = createPdf(1);
        String baseUrl = startFixedMockServer(500, "{\"detail\":\"internal error\"}");
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setDoclingUrl(baseUrl);
        properties.setDoclingTimeoutSeconds(5);
        properties.setDoclingFallbackToOpenDataLoader(false);

        DoclingRulebookExtractor extractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());

        assertThatThrownBy(() -> extractor.extract(pdfBytes))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("Docling-Serve");
    }

    @Test
    void fallsBackOrThrowsWhenDoclingAsyncTaskReportsFailureStatus() throws IOException {
        byte[] pdfBytes = createPdf(1);
        String baseUrl = startAsyncMockServer(
                "task-fail", List.of("started", "failure"), "OOM", 200, "{}",
                null, null, null, null, null);
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setDoclingUrl(baseUrl);
        properties.setDoclingTimeoutSeconds(5);
        properties.setDoclingFallbackToOpenDataLoader(false);

        DoclingRulebookExtractor strictExtractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());
        assertThatThrownBy(() -> strictExtractor.extract(pdfBytes))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("failure")
                .hasMessageContaining("OOM");

        server.stop(0);
        String fallbackUrl = startAsyncMockServer(
                "task-fail", List.of("failure"), "OOM", 200, "{}",
                null, null, null, null, null);
        properties.setDoclingUrl(fallbackUrl);
        properties.setDoclingFallbackToOpenDataLoader(true);

        DoclingRulebookExtractor fallbackExtractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());
        RulebookExtractor.ExtractedDocument doc = fallbackExtractor.extract(pdfBytes);
        assertThat(doc.markdown()).contains("<!-- page: 1 -->").contains("Combat Rules");
    }

    @Test
    void fallsBackOrThrowsWhenDoclingAsyncTaskTimesOut() throws IOException {
        byte[] pdfBytes = createPdf(1);
        String baseUrl = startAsyncMockServer(
                "task-slow", List.of("started"), null, 200, "{}",
                null, null, null, null, null);
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setDoclingUrl(baseUrl);
        properties.setDoclingTimeoutSeconds(1);
        properties.setDoclingFallbackToOpenDataLoader(false);

        DoclingRulebookExtractor strictExtractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());
        assertThatThrownBy(() -> strictExtractor.extract(pdfBytes))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("timed out");

        server.stop(0);
        String fallbackUrl = startAsyncMockServer(
                "task-slow", List.of("started"), null, 200, "{}",
                null, null, null, null, null);
        properties.setDoclingUrl(fallbackUrl);
        properties.setDoclingFallbackToOpenDataLoader(true);

        DoclingRulebookExtractor fallbackExtractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());
        RulebookExtractor.ExtractedDocument doc = fallbackExtractor.extract(pdfBytes);
        assertThat(doc.markdown()).contains("<!-- page: 1 -->").contains("Combat Rules");
    }

    @Test
    void throwsInvalidPdfExceptionOnResultFailureStatusOrMissingMarkdownWhenFallbackIsDisabled() throws IOException {
        byte[] pdfBytes = createPdf(1);
        String failureUrl = startAsyncMockServer(
                "task-res-fail", List.of("success"), null, 200, "{\"status\":\"failure\",\"document\":{}}",
                null, null, null, null, null);
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setDoclingUrl(failureUrl);
        properties.setDoclingTimeoutSeconds(5);
        properties.setDoclingFallbackToOpenDataLoader(false);

        DoclingRulebookExtractor extractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());

        assertThatThrownBy(() -> extractor.extract(pdfBytes))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("failure");

        server.stop(0);
        String missingMdUrl = startAsyncMockServer(
                "task-missing-md", List.of("success"), null, 200, "{\"status\":\"success\",\"document\":{}}",
                null, null, null, null, null);
        properties.setDoclingUrl(missingMdUrl);
        DoclingRulebookExtractor missingMdExtractor = new DoclingRulebookExtractor(properties, new OpenDataLoaderPdfExtractor());

        assertThatThrownBy(() -> missingMdExtractor.extract(pdfBytes))
                .isInstanceOf(InvalidPdfException.class)
                .hasMessageContaining("md_content");
    }

    @Test
    void delegatingExtractorRoutesByOptionAndConfigAndRejectsInvalidExtractor() throws IOException {
        String baseUrl = startAsyncMockServer(
                "task-route",
                List.of("success"),
                null,
                200,
                "{\"status\":\"success\",\"document\":{\"md_content\":\"From Docling\"}}",
                null, null, null, null, null);
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setExtractor("opendataloader");
        properties.setDoclingUrl(baseUrl);
        properties.setDoclingTimeoutSeconds(5);
        properties.setDoclingFallbackToOpenDataLoader(false);

        OpenDataLoaderPdfExtractor odl = new OpenDataLoaderPdfExtractor(properties);
        DoclingRulebookExtractor docling = new DoclingRulebookExtractor(properties, odl);
        DelegatingRulebookExtractor delegating = new DelegatingRulebookExtractor(properties, List.of(odl, docling));

        byte[] pdfBytes = createPdf(1);

        RulebookExtractor.ExtractedDocument viaDefault = delegating.extract(pdfBytes);
        assertThat(viaDefault.markdown()).contains("Combat Rules");

        RulebookExtractor.ExtractedDocument viaOverride = delegating.extract(
                pdfBytes, new RulebookExtractor.ExtractionOptions("docling", null, null));
        assertThat(viaOverride.markdown()).isEqualTo("\n\n<!-- page: 1 -->\n\nFrom Docling");

        properties.setExtractor("docling");
        RulebookExtractor.ExtractedDocument viaDoclingDefault = delegating.extract(pdfBytes);
        assertThat(viaDoclingDefault.markdown()).isEqualTo("\n\n<!-- page: 1 -->\n\nFrom Docling");

        RulebookExtractor.ExtractedDocument viaOdlOverride = delegating.extract(
                pdfBytes, new RulebookExtractor.ExtractionOptions("opendataloader", null, null));
        assertThat(viaOdlOverride.markdown()).contains("Combat Rules");

        assertThatThrownBy(() -> delegating.extract(
                pdfBytes, new RulebookExtractor.ExtractionOptions("unknown-engine", null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown-engine");
    }

    @Test
    void sanitizesLiteralAndRealTabsInHeadingsAndTablesWhilePreservingCodeBlocks() {
        String raw = "## Heiltrank\\t   \n\n"
                + "## index\\t  Auswirkungen\t\n\n"
                + "| Name\\t | Wert\t |\n"
                + "| --- | --- |\n"
                + "| Trank\\t | 5 D   |\n\n"
                + "```java\n"
                + "String keep = \"a\\tb\\tc\";   \n"
                + "```\n\n"
                + "~~~text\n"
                + "keep\\tinside tilde fence\t\n"
                + "~~~\n\n"
                + "After fence\\tline   \n";

        String sanitized = DoclingRulebookExtractor.sanitizeDoclingMarkdown(raw);

        assertThat(sanitized)
                .contains("## Heiltrank\n")
                .contains("## index Auswirkungen\n")
                .contains("| Name  | Wert  |")
                .contains("| Trank  | 5 D   |")
                .contains("String keep = \"a\\tb\\tc\";   ")
                .contains("keep\\tinside tilde fence\t")
                .contains("After fence line\n")
                .doesNotContain("## Heiltrank\\t")
                .doesNotContain("## index\\t");
    }

    private String startAsyncMockServer(
            String taskId,
            List<String> pollStatuses,
            String failureError,
            int resultStatusCode,
            String resultJson,
            AtomicReference<String> capturedSubmitPath,
            AtomicReference<String> capturedSubmitBody,
            AtomicReference<String> capturedPollPathAndQuery,
            AtomicInteger capturedPollCount,
            AtomicReference<String> capturedResultPath) throws IOException {
        AtomicInteger localPollIdx = new AtomicInteger();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/convert/file/async", exchange -> {
            if (capturedSubmitPath != null) {
                capturedSubmitPath.set(exchange.getRequestURI().getPath());
            }
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            if (capturedSubmitBody != null) {
                capturedSubmitBody.set(new String(reqBytes, StandardCharsets.UTF_8));
            }
            String body = "{\"task_id\":\"" + taskId + "\",\"task_type\":\"convert\",\"task_status\":\"pending\"}";
            writeJson(exchange, 200, body);
        });
        server.createContext("/v1/status/poll/", exchange -> {
            String rawUri = exchange.getRequestURI().toString();
            if (capturedPollPathAndQuery != null) {
                capturedPollPathAndQuery.set(rawUri);
            }
            if (capturedPollCount != null) {
                capturedPollCount.incrementAndGet();
            }
            int idx = Math.min(localPollIdx.getAndIncrement(), pollStatuses.size() - 1);
            String status = pollStatuses.get(idx);
            String errorField = (failureError != null && ("failure".equals(status) || "error".equals(status)))
                    ? ",\"error_message\":\"" + failureError + "\""
                    : "";
            String body = "{\"task_id\":\"" + taskId + "\",\"task_type\":\"convert\",\"task_status\":\"" + status + "\"" + errorField + "}";
            writeJson(exchange, 200, body);
        });
        server.createContext("/v1/result/", exchange -> {
            if (capturedResultPath != null) {
                capturedResultPath.set(exchange.getRequestURI().getPath());
            }
            writeJson(exchange, resultStatusCode, resultJson);
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String startFixedMockServer(int statusCode, String jsonBody) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            writeJson(exchange, statusCode, jsonBody);
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private void writeJson(com.sun.net.httpserver.HttpExchange exchange, int statusCode, String jsonBody)
            throws IOException {
        byte[] respBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(statusCode, respBytes.length);
        exchange.getResponseBody().write(respBytes);
        exchange.close();
    }

    private int findUnusedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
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
