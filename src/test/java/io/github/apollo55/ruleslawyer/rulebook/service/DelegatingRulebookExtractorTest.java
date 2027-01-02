package io.github.apollo55.ruleslawyer.rulebook.service;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DelegatingRulebookExtractorTest {

    @Test
    void autoDiscoversCustomPluginsAndRoutesByConfigOrPerRequestOverride() {
        PdfExtractorProperties properties = new PdfExtractorProperties();
        properties.setExtractor("opendataloader");

        NamedRulebookExtractor odl = stub("opendataloader", "from-odl", () -> {});
        NamedRulebookExtractor docling = stub("docling", "from-docling", () -> {});
        NamedRulebookExtractor mistral = stub("mistral-ocr", "from-mistral", () -> {});
        NamedRulebookExtractor customPlugin = stub("llamaparse", "from-llamaparse", () -> {});

        DelegatingRulebookExtractor delegating = new DelegatingRulebookExtractor(
                properties, List.of(odl, docling, mistral, customPlugin));

        assertThat(delegating.availableExtractorIds())
                .containsExactly("opendataloader", "docling", "mistral-ocr", "llamaparse");

        assertThat(delegating.extract(new byte[]{1}).markdown()).isEqualTo("from-odl");
        assertThat(delegating.extract(
                new byte[]{1}, new RulebookExtractor.ExtractionOptions("  LlamaParse ", null, null)).markdown())
                .isEqualTo("from-llamaparse");

        properties.setExtractor("mistral-ocr");
        assertThat(delegating.extract(new byte[]{1}).markdown()).isEqualTo("from-mistral");
    }

    @Test
    void rejectsUnknownExtractorIdsListingRegisteredBackends() {
        PdfExtractorProperties properties = new PdfExtractorProperties();
        DelegatingRulebookExtractor delegating = new DelegatingRulebookExtractor(
                properties,
                List.of(stub("opendataloader", "odl", () -> {}), stub("mistral-ocr", "mis", () -> {}))
        );

        assertThatThrownBy(() -> delegating.validateOptions(
                new RulebookExtractor.ExtractionOptions("unknown-engine", null, null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown-engine")
                .hasMessageContaining("opendataloader")
                .hasMessageContaining("mistral-ocr");
    }

    @Test
    void rejectsDuplicateExtractorIdsAndBlankIdsOnStartup() {
        PdfExtractorProperties properties = new PdfExtractorProperties();

        assertThatThrownBy(() -> new DelegatingRulebookExtractor(
                properties,
                List.of(stub("mistral-ocr", "a", () -> {}), stub("MISTRAL-OCR", "b", () -> {}))
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate PDF extractor id");

        assertThatThrownBy(() -> new DelegatingRulebookExtractor(
                properties,
                List.of(stub("   ", "a", () -> {}))
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("blank extractorId");
    }

    @Test
    void invokesValidateConfigurationFailFastInValidateOptions() {
        PdfExtractorProperties properties = new PdfExtractorProperties();
        AtomicBoolean validated = new AtomicBoolean(false);
        NamedRulebookExtractor mistral = stub("mistral-ocr", "unused", () -> {
            validated.set(true);
            throw new IllegalStateException("Mistral OCR extractor is not configured");
        });

        DelegatingRulebookExtractor delegating = new DelegatingRulebookExtractor(
                properties, List.of(stub("opendataloader", "odl", () -> {}), mistral));

        assertThatThrownBy(() -> delegating.validateOptions(
                new RulebookExtractor.ExtractionOptions("mistral-ocr", "xycut", true)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not configured");
        assertThat(validated.get()).isTrue();
    }

    private NamedRulebookExtractor stub(String id, String markdown, Runnable configValidator) {
        return new NamedRulebookExtractor() {
            @Override
            public String extractorId() {
                return id;
            }

            @Override
            public void validateConfiguration() {
                configValidator.run();
            }

            @Override
            public ExtractedDocument extract(byte[] pdfBytes) {
                return new ExtractedDocument(1, markdown);
            }
        };
    }
}
