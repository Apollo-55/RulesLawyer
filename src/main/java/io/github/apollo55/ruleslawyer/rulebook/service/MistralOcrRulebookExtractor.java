package io.github.apollo55.ruleslawyer.rulebook.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * {@link RulebookExtractor} implementation backed by the managed Mistral OCR API.
 *
 * <p>Per PDF chunk (split automatically when exceeding configured byte/page limits), uploads
 * the PDF via Mistral's Files API ({@code POST /v1/files}, {@code purpose=ocr}), invokes
 * {@code POST /v1/ocr}, inlines any separate table entries, maps pages to sequential
 * {@code <!-- page: N -->} markers, and deletes the remote file in a {@code finally} block
 * when {@code deleteUploadedFile} is enabled.
 */
@Service
public class MistralOcrRulebookExtractor extends AbstractCloudRulebookExtractor {

    private static final Logger log = LoggerFactory.getLogger(MistralOcrRulebookExtractor.class);

    private static final String FILES_ENDPOINT = "/v1/files";
    private static final String FILE_DELETE_TEMPLATE = "/v1/files/{fileId}";
    private static final String OCR_ENDPOINT = "/v1/ocr";
    private static final String PROVIDER_NAME = "Mistral OCR";
    private static final String API_KEY_HINT = "MISTRAL_API_KEY (ruleslawyer.pdf.mistral.api-key)";
    private static final String DEFAULT_DOCUMENT_TYPE = "file";

    private final RestClient restClient;

    /**
     * Creates a Mistral OCR extractor using standard retry sleeping.
     *
     * @param properties                 shared PDF extraction configuration properties
     * @param openDataLoaderPdfExtractor fallback extractor used when explicitly enabled
     */
    @Autowired
    public MistralOcrRulebookExtractor(
            PdfExtractorProperties properties,
            OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor
    ) {
        this(properties, openDataLoaderPdfExtractor, Thread::sleep);
    }

    /**
     * Creates a Mistral OCR extractor with a custom retry sleeper for deterministic tests.
     *
     * @param properties                 shared PDF extraction configuration properties
     * @param openDataLoaderPdfExtractor fallback extractor used when explicitly enabled
     * @param sleeper                    sleep hook invoked between retry attempts
     */
    MistralOcrRulebookExtractor(
            PdfExtractorProperties properties,
            OpenDataLoaderPdfExtractor openDataLoaderPdfExtractor,
            CloudApiRetrySupport.Sleeper sleeper
    ) {
        super(properties, openDataLoaderPdfExtractor, sleeper);
        int timeoutSec = Math.max(1, properties.getMistral().getTimeoutSeconds());
        this.restClient = createRestClient(Math.min(30, timeoutSec), Math.max(10, timeoutSec));
    }

    @Override
    public String extractorId() {
        return PdfExtractorProperties.EXTRACTOR_MISTRAL_OCR;
    }

    @Override
    protected String providerDisplayName() {
        return PROVIDER_NAME;
    }

    @Override
    protected String apiKey() {
        return properties().getMistral().getApiKey();
    }

    @Override
    protected String apiKeyEnvHint() {
        return API_KEY_HINT;
    }

    @Override
    protected int timeoutSeconds() {
        return properties().getMistral().getTimeoutSeconds();
    }

    @Override
    protected long maxChunkBytes() {
        return properties().getMistral().getMaxChunkBytes();
    }

    @Override
    protected int maxPagesPerChunk() {
        return properties().getMistral().getMaxPagesPerChunk();
    }

    @Override
    protected boolean fallbackToOpenDataLoader() {
        return properties().getMistral().isFallbackToOpenDataLoader();
    }

    @Override
    protected List<MarkdownExtractorSupport.PageMarkdown> extractChunk(
            PdfChunkSplitter.PdfChunk chunk,
            ExtractionOptions options,
            Instant deadline
    ) {
        PdfExtractorProperties.Mistral config = properties().getMistral();
        String baseUrl = MarkdownExtractorSupport.normalizeBaseUrl(config.getBaseUrl());
        String key = config.getApiKey().trim();

        String fileId = uploadFile(baseUrl, key, chunk, deadline);
        try {
            MistralOcrResponse response = runOcr(baseUrl, key, config.getModel(), fileId, deadline);
            return mapPages(chunk, response);
        } finally {
            if (config.isDeleteUploadedFile()) {
                deleteRemoteFileBestEffort(baseUrl, key, fileId);
            }
        }
    }

    private String uploadFile(String baseUrl, String key, PdfChunkSplitter.PdfChunk chunk, Instant deadline) {
        MistralFileUploadResponse response = executeWithRetry("file upload", deadline, () ->
                restClient.post()
                        .uri(baseUrl + FILES_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                        .contentType(MediaType.MULTIPART_FORM_DATA)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(buildUploadMultipart(chunk.bytes()))
                        .retrieve()
                        .body(MistralFileUploadResponse.class)
        );
        if (response == null || response.id() == null || response.id().isBlank()) {
            throw new CloudApiRetrySupport.CloudExtractionException(
                    "Mistral OCR file upload response did not include an id"
            );
        }
        String fileId = response.id().trim();
        log.debug("Uploaded Mistral OCR file {} for chunk starting at page {} ({} pages)",
                fileId, chunk.startPageOneBased(), chunk.pageCount());
        return fileId;
    }

    private MistralOcrResponse runOcr(
            String baseUrl,
            String key,
            String model,
            String fileId,
            Instant deadline
    ) {
        MistralOcrRequest request = new MistralOcrRequest(
                model,
                new MistralFileDocument(DEFAULT_DOCUMENT_TYPE, fileId),
                false
        );
        MistralOcrResponse response = executeWithRetry("OCR conversion", deadline, () ->
                restClient.post()
                        .uri(baseUrl + OCR_ENDPOINT)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(request)
                        .retrieve()
                        .body(MistralOcrResponse.class)
        );
        if (response == null || response.pages() == null || response.pages().isEmpty()) {
            throw new CloudApiRetrySupport.CloudExtractionException(
                    "Mistral OCR response did not include any pages"
            );
        }
        return response;
    }

    private List<MarkdownExtractorSupport.PageMarkdown> mapPages(
            PdfChunkSplitter.PdfChunk chunk,
            MistralOcrResponse response
    ) {
        return response.pages().stream()
                .sorted(Comparator.comparingInt(MistralOcrPage::index))
                .map(page -> new MarkdownExtractorSupport.PageMarkdown(
                        chunk.startPageOneBased() + page.index(),
                        inlineTables(page.markdown(), page.tables())
                ))
                .toList();
    }

    private String inlineTables(String markdown, List<MistralOcrTable> tables) {
        String resolved = markdown == null ? "" : markdown;
        if (tables == null || tables.isEmpty()) {
            return resolved;
        }
        for (MistralOcrTable table : tables) {
            if (table == null || table.id() == null || table.id().isBlank()
                    || table.content() == null || table.content().isBlank()) {
                continue;
            }
            String placeholder = "[" + table.id() + "](" + table.id() + ")";
            resolved = resolved.replace(placeholder, table.content());
        }
        return resolved;
    }

    private void deleteRemoteFileBestEffort(String baseUrl, String key, String fileId) {
        try {
            restClient.delete()
                    .uri(baseUrl + FILE_DELETE_TEMPLATE, fileId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + key)
                    .retrieve()
                    .toBodilessEntity();
            log.debug("Deleted temporary Mistral OCR file {}", fileId);
        } catch (RuntimeException ex) {
            String safeMessage = CloudApiRetrySupport.sanitizeMessage(ex.getMessage(), key);
            log.warn("Failed to delete temporary Mistral OCR file {}: {}", fileId, safeMessage);
        }
    }

    private MultiValueMap<String, Object> buildUploadMultipart(byte[] pdfBytes) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        ByteArrayResource pdfResource = new ByteArrayResource(pdfBytes) {
            @Override
            public String getFilename() {
                return "input.pdf";
            }
        };
        HttpHeaders fileHeaders = new HttpHeaders();
        fileHeaders.setContentType(MediaType.APPLICATION_PDF);
        body.add("purpose", "ocr");
        body.add("file", new HttpEntity<>(pdfResource, fileHeaders));
        return body;
    }

    record MistralOcrRequest(String model, MistralFileDocument document, boolean include_image_base64) {}

    record MistralFileDocument(String type, String file_id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MistralFileUploadResponse(String id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MistralOcrResponse(List<MistralOcrPage> pages) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MistralOcrPage(int index, String markdown, List<MistralOcrTable> tables) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record MistralOcrTable(String id, String content) {}
}
