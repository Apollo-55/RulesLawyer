package io.github.apollo55.ruleslawyer.rulebook.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingOptions;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates vector embeddings for search queries and rulebook chunks using Spring AI's
 * {@link EmbeddingModel}.
 *
 * <p>Embedding support is resolved lazily via {@link ObjectProvider} so the service degrades
 * gracefully when no {@link EmbeddingModel} bean is configured. Inputs are formatted with
 * model-appropriate prefixes (defaulting to E5 {@code "query: "} / {@code "passage: "}
 * prefixes when a Transformers E5 model is active), processed in configured batches, and
 * validated against {@link EmbeddingProperties#getDimensions()}.
 */
@Service
public class ChunkEmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(ChunkEmbeddingService.class);

    private static final String DEFAULT_TRANSFORMERS_MODEL = "multilingual-e5-small";
    private static final String DEFAULT_GOOGLE_GENAI_MODEL = "gemini-embedding-001";
    private static final String DEFAULT_OPENAI_MODEL = "text-embedding-3-small";
    private static final String E5_QUERY_PREFIX = "query: ";
    private static final String E5_DOCUMENT_PREFIX = "passage: ";
    private static final long MIN_RETRY_HINT_DELAY_MS = 500L;
    private static final long RETRY_HINT_BUFFER_MS = 1000L;
    private static final List<String> RATE_LIMIT_MARKERS = List.of(
            "429",
            "resource_exhausted",
            "too many requests",
            "rate limit",
            "rate_limit",
            "quota exceeded"
    );
    private static final Pattern RETRY_DELAY_JSON_PATTERN = Pattern.compile(
            "\"retryDelay\"\\s*:\\s*\"?(\\d+(?:\\.\\d+)?)s\"?",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern RETRY_IN_PATTERN = Pattern.compile(
            "retry in\\s+(\\d+(?:\\.\\d+)?)\\s*s",
            Pattern.CASE_INSENSITIVE
    );

    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;
    private final EmbeddingProperties properties;
    private final Environment environment;
    private final Sleeper sleeper;

    /**
     * Abstraction over thread sleeping so unit tests can verify retry and batch throttling delays
     * without waiting in real time.
     */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    /**
     * Payload describing a single rulebook chunk to embed.
     *
     * @param chunkId     identifier of the persisted chunk
     * @param sectionPath hierarchical section heading path prepended as context when non-blank
     * @param content     chunk text content
     */
    public record ChunkEmbeddingInput(Long chunkId, String sectionPath, String content) {
    }

    /**
     * Creates a service without a Spring {@link Environment} for model-name inspection.
     *
     * @param embeddingModelProvider optional provider for the active {@link EmbeddingModel}
     * @param properties             embedding configuration properties
     */
    public ChunkEmbeddingService(
            ObjectProvider<EmbeddingModel> embeddingModelProvider,
            EmbeddingProperties properties
    ) {
        this(embeddingModelProvider, properties, null);
    }

    /**
     * Creates a service that resolves embedding model metadata from both the bean type and
     * Spring {@link Environment} properties.
     *
     * @param embeddingModelProvider optional provider for the active {@link EmbeddingModel}
     * @param properties             embedding configuration properties
     * @param environment            Spring environment used to inspect provider model properties; may be {@code null}
     */
    @Autowired
    public ChunkEmbeddingService(
            ObjectProvider<EmbeddingModel> embeddingModelProvider,
            EmbeddingProperties properties,
            Environment environment
    ) {
        this(embeddingModelProvider, properties, environment, Thread::sleep);
    }

    /**
     * Package-private constructor allowing tests to supply a custom {@link Sleeper}.
     */
    ChunkEmbeddingService(
            ObjectProvider<EmbeddingModel> embeddingModelProvider,
            EmbeddingProperties properties,
            Environment environment,
            Sleeper sleeper
    ) {
        this.embeddingModelProvider = embeddingModelProvider;
        this.properties = properties;
        this.environment = environment;
        this.sleeper = sleeper != null ? sleeper : Thread::sleep;
    }

    /**
     * Checks whether an {@link EmbeddingModel} bean is currently available.
     *
     * @return {@code true} if an {@link EmbeddingModel} is configured, {@code false} otherwise
     */
    public boolean isEnabled() {
        return embeddingModelProvider.getIfAvailable() != null;
    }

    /**
     * Returns a normalized {@code "<provider>:<model>"} identifier for the active
     * {@link EmbeddingModel}, or {@code null} if embedding is disabled.
     *
     * @return active model identifier, or {@code null} when no {@link EmbeddingModel} is available
     */
    public String activeModelId() {
        EmbeddingModel model = embeddingModelProvider.getIfAvailable();
        if (model == null) {
            return null;
        }
        String provider = detectProvider(model);
        String modelName = detectModelName(provider, model);
        return provider + ":" + modelName;
    }

    /**
     * Generates a single embedding vector for the given search query.
     *
     * @param query user search query; must not be {@code null} or blank
     * @return embedding vector whose length matches {@link EmbeddingProperties#getDimensions()}
     * @throws IllegalArgumentException if {@code query} is {@code null} or blank
     * @throws IllegalStateException    if no {@link EmbeddingModel} is available, batching config is invalid,
     *                                  or the model returns an invalid response or unexpected dimensions
     */
    public float[] embedQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        EmbeddingModel model = requireEnabledModel();
        String formatted = resolveQueryPrefix() + query.strip();
        return callInBatches(model, List.of(formatted)).get(0);
    }

    /**
     * Generates embedding vectors for an ordered list of rulebook chunks.
     *
     * @param inputs ordered chunk payloads to embed; may be {@code null} or empty
     * @return embedding vectors aligned one-to-one with {@code inputs}, or an empty list if {@code inputs}
     *         is {@code null} or empty
     * @throws IllegalArgumentException if any element in {@code inputs} is {@code null}
     * @throws IllegalStateException    if no {@link EmbeddingModel} is available, batching config is invalid,
     *                                  or the model returns an invalid response or unexpected dimensions
     */
    public List<float[]> embedChunks(List<ChunkEmbeddingInput> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        EmbeddingModel model = requireEnabledModel();
        String docPrefix = resolveDocumentPrefix();
        List<String> texts = new ArrayList<>(inputs.size());
        for (ChunkEmbeddingInput input : inputs) {
            texts.add(formatChunkInput(input, docPrefix));
        }
        return callInBatches(model, texts);
    }

    private EmbeddingModel requireEnabledModel() {
        EmbeddingModel model = embeddingModelProvider.getIfAvailable();
        if (model == null) {
            throw new IllegalStateException("Embedding model is not enabled");
        }
        return model;
    }

    private String formatChunkInput(ChunkEmbeddingInput input, String docPrefix) {
        if (input == null) {
            throw new IllegalArgumentException("ChunkEmbeddingInput must not be null");
        }
        String content = input.content() == null ? "" : input.content();
        // Prepend the hierarchical section path so retrieval embeddings capture heading context.
        String body;
        if (input.sectionPath() != null && !input.sectionPath().isBlank()) {
            body = "Section: " + input.sectionPath().strip() + "\n\n" + content;
        } else {
            body = content;
        }
        return docPrefix + body;
    }

    private List<float[]> callInBatches(EmbeddingModel model, List<String> texts) {
        int expectedDimensions = properties.getDimensions();
        if (expectedDimensions <= 0) {
            throw new IllegalStateException("Embedding dimensions must be positive: " + expectedDimensions);
        }
        int batchSize = properties.getBatchSize();
        if (batchSize <= 0) {
            throw new IllegalStateException("Embedding batchSize must be positive: " + batchSize);
        }

        List<float[]> allVectors = new ArrayList<>(texts.size());
        EmbeddingOptions options = EmbeddingOptions.builder().build();
        int totalBatches = texts.isEmpty() ? 0 : (texts.size() - 1) / batchSize + 1;
        int batchNumber = 0;

        for (int start = 0; start < texts.size(); start += batchSize) {
            batchNumber++;
            if (start > 0 && properties.getBatchDelayMs() > 0) {
                sleep(properties.getBatchDelayMs());
            }
            int end = Math.min(start + batchSize, texts.size());
            List<String> batch = texts.subList(start, end);

            EmbeddingResponse response = callBatchWithRetry(model, batch, options, batchNumber, totalBatches, start, end);
            if (response == null || response.getResults() == null) {
                throw new IllegalStateException("EmbeddingModel returned null response");
            }
            List<Embedding> results = response.getResults();
            if (results.size() != batch.size()) {
                throw new IllegalStateException(
                        "Expected " + batch.size() + " embeddings but received " + results.size()
                );
            }

            // Reorder by explicit result indices when all providers emit them; otherwise preserve response order.
            boolean allIndexed = results.stream().allMatch(e -> e.getIndex() != null);
            float[][] ordered = new float[batch.size()][];
            if (allIndexed) {
                int minIdx = Integer.MAX_VALUE;
                int maxIdx = Integer.MIN_VALUE;
                for (Embedding embedding : results) {
                    int idx = embedding.getIndex();
                    minIdx = Math.min(minIdx, idx);
                    maxIdx = Math.max(maxIdx, idx);
                }
                final int baseIndex;
                if (minIdx == 0 && maxIdx == batch.size() - 1) {
                    baseIndex = 0;
                } else if (minIdx == 1 && maxIdx == batch.size()) {
                    // Spring AI's TransformersEmbeddingModel emits 1-based indices via AtomicInteger.incrementAndGet()
                    baseIndex = 1;
                } else {
                    throw new IllegalStateException(
                            "Embedding index out of bounds: min=" + minIdx + ", max=" + maxIdx + ", batchSize=" + batch.size()
                    );
                }
                for (Embedding embedding : results) {
                    int zeroBased = embedding.getIndex() - baseIndex;
                    if (ordered[zeroBased] != null) {
                        throw new IllegalStateException("Duplicate embedding index: " + embedding.getIndex());
                    }
                    ordered[zeroBased] = validateVector(embedding.getOutput(), expectedDimensions);
                }
            } else {
                // Fall back to positional ordering when the EmbeddingModel omits per-item indices.
                for (int i = 0; i < results.size(); i++) {
                    ordered[i] = validateVector(results.get(i).getOutput(), expectedDimensions);
                }
            }
            Collections.addAll(allVectors, ordered);
        }

        return allVectors;
    }

    private EmbeddingResponse callBatchWithRetry(
            EmbeddingModel model,
            List<String> batch,
            EmbeddingOptions options,
            int batchNumber,
            int totalBatches,
            int start,
            int end
    ) {
        int maxRetries = Math.max(0, properties.getMaxRetries());
        for (int attempt = 0; ; attempt++) {
            try {
                return model.call(new EmbeddingRequest(batch, options));
            } catch (RuntimeException ex) {
                if (!isRateLimitError(ex) || attempt >= maxRetries) {
                    throw ex;
                }
                long delayMs = resolveRetryDelayMs(ex, attempt);
                log.warn(
                        "Embedding rate limit hit on batch {}/{} (items {}-{}), attempt {}/{}; retrying in {} ms: {}",
                        batchNumber,
                        totalBatches,
                        start,
                        end - 1,
                        attempt + 1,
                        maxRetries,
                        delayMs,
                        ex.getMessage()
                );
                sleep(delayMs);
            }
        }
    }

    private boolean isRateLimitError(Throwable error) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = error;
        while (current != null && visited.add(current)) {
            String className = current.getClass().getName().toLowerCase(Locale.ROOT);
            String message = current.getMessage() != null ? current.getMessage().toLowerCase(Locale.ROOT) : "";
            for (String marker : RATE_LIMIT_MARKERS) {
                if (className.contains(marker) || message.contains(marker)) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private long resolveRetryDelayMs(Throwable error, int attempt) {
        Long hintedSecondsMs = parseRetryDelayHintMs(error);
        if (hintedSecondsMs != null) {
            return hintedSecondsMs;
        }
        return computeExponentialBackoffMs(attempt);
    }

    private Long parseRetryDelayHintMs(Throwable error) {
        double maxSeconds = -1.0;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Throwable current = error;
        while (current != null && visited.add(current)) {
            String message = current.getMessage();
            if (message != null && !message.isBlank()) {
                maxSeconds = Math.max(maxSeconds, extractMaxSeconds(RETRY_DELAY_JSON_PATTERN, message));
                maxSeconds = Math.max(maxSeconds, extractMaxSeconds(RETRY_IN_PATTERN, message));
            }
            current = current.getCause();
        }
        if (maxSeconds < 0.0) {
            return null;
        }
        long maxDelay = Math.max(MIN_RETRY_HINT_DELAY_MS, properties.getMaxRetryDelayMs());
        double delayMs = Math.ceil(maxSeconds) * 1000.0 + RETRY_HINT_BUFFER_MS;
        if (!Double.isFinite(delayMs) || delayMs >= maxDelay) {
            return maxDelay;
        }
        return Math.max(MIN_RETRY_HINT_DELAY_MS, (long) delayMs);
    }

    private double extractMaxSeconds(Pattern pattern, String message) {
        double max = -1.0;
        Matcher matcher = pattern.matcher(message);
        while (matcher.find()) {
            try {
                double parsed = Double.parseDouble(matcher.group(1));
                if (Double.isFinite(parsed) && parsed >= 0.0) {
                    max = Math.max(max, parsed);
                }
            } catch (NumberFormatException ignored) {
                // Ignore unparseable numbers and continue checking remaining matches.
            }
        }
        return max;
    }

    private long computeExponentialBackoffMs(int attempt) {
        long maxDelay = Math.max(0L, properties.getMaxRetryDelayMs());
        long initialDelay = Math.max(0L, properties.getInitialRetryDelayMs());
        if (maxDelay == 0L || initialDelay == 0L) {
            return 0L;
        }
        if (attempt >= 62) {
            return maxDelay;
        }
        long multiplier = 1L << attempt;
        if (initialDelay > maxDelay / multiplier) {
            return maxDelay;
        }
        return initialDelay * multiplier;
    }

    private void sleep(long millis) {
        if (millis <= 0L) {
            return;
        }
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting between embedding requests", ex);
        }
    }

    private float[] validateVector(float[] vector, int expectedDimensions) {
        if (vector == null) {
            throw new IllegalStateException("Embedding vector must not be null");
        }
        if (vector.length != expectedDimensions) {
            throw new IllegalStateException(
                    "Expected embedding dimension " + expectedDimensions + " but got " + vector.length
            );
        }
        return vector;
    }

    private String resolveQueryPrefix() {
        if (properties.getQueryPrefix() != null) {
            return properties.getQueryPrefix();
        }
        return isTransformersE5Active() ? E5_QUERY_PREFIX : "";
    }

    private String resolveDocumentPrefix() {
        if (properties.getDocumentPrefix() != null) {
            return properties.getDocumentPrefix();
        }
        return isTransformersE5Active() ? E5_DOCUMENT_PREFIX : "";
    }

    private boolean isTransformersE5Active() {
        String modelId = activeModelId();
        if (modelId == null) {
            return false;
        }
        String lower = modelId.toLowerCase(Locale.ROOT);
        return lower.startsWith("transformers:") && lower.contains("e5");
    }

    private String detectProvider(EmbeddingModel model) {
        // Inspect the runtime class name first so auto-configured or proxied beans resolve deterministically.
        String className = model.getClass().getName().toLowerCase(Locale.ROOT);
        if (className.contains("transformers")) {
            return "transformers";
        }
        if (className.contains("google") || className.contains("genai")) {
            return "google-genai";
        }
        if (className.contains("openai")) {
            return "openai";
        }
        // Fall back to Spring AI's configured embedding provider property when the bean class name is generic.
        String configuredProvider = firstNonBlank(
                getEnvProperty("spring.ai.model.embedding"),
                getEnvProperty("spring.ai.model.embedding.text")
        );
        if (configuredProvider != null && !configuredProvider.isBlank()
                && !"none".equalsIgnoreCase(configuredProvider.strip())) {
            return configuredProvider.strip().toLowerCase(Locale.ROOT);
        }
        if (className.contains("test")) {
            return "test";
        }
        return "custom";
    }

    private String detectModelName(String provider, EmbeddingModel model) {
        String configured = switch (provider) {
            case "transformers" -> firstNonBlank(
                    getEnvProperty("spring.ai.embedding.transformer.onnx.model-uri"),
                    getEnvProperty("spring.ai.embedding.transformer.tokenizer.uri")
            );
            case "google-genai" -> firstNonBlank(
                    getEnvProperty("spring.ai.google.genai.embedding.text.model"),
                    getEnvProperty("spring.ai.google.genai.embedding.text.options.model"),
                    getEnvProperty("spring.ai.google.genai.embedding.options.model")
            );
            case "openai" -> getEnvProperty("spring.ai.openai.embedding.options.model");
            default -> null;
        };

        if (configured != null) {
            return normalizeModelName(configured);
        }

        return switch (provider) {
            case "transformers" -> DEFAULT_TRANSFORMERS_MODEL;
            case "google-genai" -> DEFAULT_GOOGLE_GENAI_MODEL;
            case "openai" -> DEFAULT_OPENAI_MODEL;
            case "test" -> "deterministic-" + properties.getDimensions();
            default -> model.getClass().getSimpleName().isBlank()
                    ? "embedding-model"
                    : model.getClass().getSimpleName();
        };
    }

    private String normalizeModelName(String raw) {
        String trimmed = raw.strip();
        // Drop URI query parameters (e.g., download or revision flags) before extracting the model name.
        int queryIdx = trimmed.indexOf('?');
        if (queryIdx >= 0) {
            trimmed = trimmed.substring(0, queryIdx);
        }
        // Hugging Face URIs follow ".../huggingface.co/<org>/<repo>/..."; keep the <repo> segment.
        if (trimmed.contains("huggingface.co/")) {
            int hfIdx = trimmed.indexOf("huggingface.co/");
            String afterHf = trimmed.substring(hfIdx + "huggingface.co/".length());
            String[] parts = afterHf.split("/");
            if (parts.length >= 2) {
                return parts[1];
            }
        }
        // For local/classpath ONNX file paths (e.g., ".../multilingual-e5-small/model.onnx"), use the parent folder name.
        if (trimmed.endsWith(".onnx")) {
            int lastSlash = trimmed.lastIndexOf('/');
            if (lastSlash > 0) {
                trimmed = trimmed.substring(0, lastSlash);
            }
        }
        int slashIdx = trimmed.lastIndexOf('/');
        if (slashIdx >= 0 && slashIdx + 1 < trimmed.length()) {
            return trimmed.substring(slashIdx + 1);
        }
        return trimmed;
    }

    private String getEnvProperty(String key) {
        return environment != null ? environment.getProperty(key) : null;
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }
}
