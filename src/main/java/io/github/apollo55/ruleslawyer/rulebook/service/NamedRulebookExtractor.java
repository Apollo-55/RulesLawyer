package io.github.apollo55.ruleslawyer.rulebook.service;

/**
 * {@link RulebookExtractor} with a stable identifier for automatic registry discovery in
 * {@link DelegatingRulebookExtractor}.
 *
 * <p>Implementations registered as Spring beans are discovered automatically without modifying
 * the delegating router or controller.
 */
public interface NamedRulebookExtractor extends RulebookExtractor {

    /**
     * Returns the normalized lowercase identifier for this extractor backend
     * (for example {@code "opendataloader"}, {@code "docling"}, or {@code "mistral-ocr"}).
     *
     * @return unique non-blank extractor identifier
     */
    String extractorId();

    /**
     * Validates that this extractor is properly configured to run (for example checking that
     * required API keys are present and not set to {@code "disabled"}).
     *
     * <p>Called fail-fast before queuing asynchronous import jobs or executing synchronous
     * extraction.
     *
     * @throws IllegalStateException if required configuration is missing or invalid
     */
    default void validateConfiguration() {
        // No extra configuration required by default.
    }
}
