package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Primary {@link RulebookExtractor} that discovers all {@link NamedRulebookExtractor} beans
 * automatically and routes PDF conversion requests based on per-request {@link ExtractionOptions}
 * or configured {@link PdfExtractorProperties}.
 *
 * <p>Implements {@link RulebookExtractor} (not {@link NamedRulebookExtractor}) to avoid circular
 * dependency injection when collecting backend beans.
 */
@Primary
@Service
public class DelegatingRulebookExtractor implements RulebookExtractor {

    private final PdfExtractorProperties properties;
    private final Map<String, NamedRulebookExtractor> extractorsById;

    /**
     * Creates a delegating extractor backed by all registered {@link NamedRulebookExtractor} beans.
     *
     * @param properties PDF extraction configuration properties
     * @param extractors discovered named extractor implementations
     * @throws IllegalStateException if any extractor has a blank or duplicate identifier
     */
    @Autowired
    public DelegatingRulebookExtractor(
            PdfExtractorProperties properties,
            List<NamedRulebookExtractor> extractors
    ) {
        this.properties = properties;
        Map<String, NamedRulebookExtractor> registry = new LinkedHashMap<>();
        if (extractors != null) {
            for (NamedRulebookExtractor extractor : extractors) {
                String id = PdfExtractorProperties.normalizeExtractorId(extractor.extractorId());
                if (id.isEmpty()) {
                    throw new IllegalStateException(
                            "NamedRulebookExtractor " + extractor.getClass().getName() + " returned a blank extractorId"
                    );
                }
                NamedRulebookExtractor existing = registry.putIfAbsent(id, extractor);
                if (existing != null) {
                    throw new IllegalStateException(
                            "Duplicate PDF extractor id '%s' registered by %s and %s"
                                    .formatted(id, existing.getClass().getName(), extractor.getClass().getName())
                    );
                }
            }
        }
        this.extractorsById = Collections.unmodifiableMap(registry);
    }

    /**
     * Returns the registered extractor identifiers in discovery order.
     *
     * @return immutable set of supported extractor IDs
     */
    public Set<String> availableExtractorIds() {
        return extractorsById.keySet();
    }

    /**
     * Validates and normalizes extraction options against the discovered extractor registry and
     * runs the selected backend's {@link NamedRulebookExtractor#validateConfiguration()} check.
     *
     * @param options optional per-request extraction options; {@code null} uses configured defaults
     * @return normalized extraction options
     * @throws IllegalArgumentException if the effective extractor ID or reading order is unsupported
     * @throws IllegalStateException    if the selected extractor is missing required configuration
     */
    @Override
    public ExtractionOptions validateOptions(ExtractionOptions options) {
        ExtractionOptions effective = options != null ? options : ExtractionOptions.defaults();
        NamedRulebookExtractor backend = resolveBackend(effective.extractor());
        String normalizedExtractor = (effective.extractor() != null && !effective.extractor().isBlank())
                ? PdfExtractorProperties.normalizeExtractorId(effective.extractor())
                : null;
        String validatedReadingOrder = (effective.readingOrder() != null && !effective.readingOrder().isBlank())
                ? PdfExtractorProperties.validateReadingOrder(effective.readingOrder())
                : null;
        backend.validateConfiguration();
        return new ExtractionOptions(normalizedExtractor, validatedReadingOrder, effective.useStructTree());
    }

    /**
     * Routes extraction using the default configured extractor backend.
     *
     * @param pdfBytes raw PDF document bytes
     * @return extracted document containing the total page count and Markdown content
     * @throws InvalidPdfException      if the PDF is empty, invalid, or fails extraction
     * @throws IllegalArgumentException if the configured extractor name is unsupported
     * @throws IllegalStateException    if the selected extractor is missing required configuration
     */
    @Override
    public ExtractedDocument extract(byte[] pdfBytes) {
        return extract(pdfBytes, ExtractionOptions.defaults());
    }

    /**
     * Validates options and routes extraction to the effective backend resolved from
     * {@code options.extractor()} or {@link PdfExtractorProperties#getExtractor()}.
     *
     * @param pdfBytes raw PDF document bytes
     * @param options  optional per-request overrides; {@code null} uses configured defaults
     * @return extracted document containing the total page count and Markdown content
     * @throws InvalidPdfException      if the PDF is empty, invalid, or fails extraction
     * @throws IllegalArgumentException if the effective extractor name or reading order is unsupported
     * @throws IllegalStateException    if the selected extractor is missing required configuration
     */
    @Override
    public ExtractedDocument extract(byte[] pdfBytes, ExtractionOptions options) {
        ExtractionOptions validated = validateOptions(options);
        NamedRulebookExtractor backend = resolveBackend(validated.extractor());
        return backend.extract(pdfBytes, validated);
    }

    private NamedRulebookExtractor resolveBackend(String override) {
        String candidate = (override != null && !override.isBlank()) ? override : properties.getExtractor();
        String normalized = PdfExtractorProperties.normalizeExtractorId(candidate);
        NamedRulebookExtractor backend = extractorsById.get(normalized);
        if (backend == null) {
            throw new IllegalArgumentException(
                    "Unsupported PDF extractor '%s'; expected one of: %s"
                            .formatted(candidate, String.join(", ", extractorsById.keySet()))
            );
        }
        return backend;
    }
}
