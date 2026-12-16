package io.github.apollo55.ruleslawyer.rulebook.service;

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
import java.util.List;
import java.util.Locale;

@Service
public class ChunkEmbeddingService {

    private static final String DEFAULT_TRANSFORMERS_MODEL = "multilingual-e5-small";
    private static final String DEFAULT_GOOGLE_GENAI_MODEL = "gemini-embedding-001";
    private static final String DEFAULT_OPENAI_MODEL = "text-embedding-3-small";
    private static final String E5_QUERY_PREFIX = "query: ";
    private static final String E5_DOCUMENT_PREFIX = "passage: ";

    private final ObjectProvider<EmbeddingModel> embeddingModelProvider;
    private final EmbeddingProperties properties;
    private final Environment environment;

    public record ChunkEmbeddingInput(Long chunkId, String sectionPath, String content) {
    }

    public ChunkEmbeddingService(
            ObjectProvider<EmbeddingModel> embeddingModelProvider,
            EmbeddingProperties properties
    ) {
        this(embeddingModelProvider, properties, null);
    }

    @Autowired
    public ChunkEmbeddingService(
            ObjectProvider<EmbeddingModel> embeddingModelProvider,
            EmbeddingProperties properties,
            Environment environment
    ) {
        this.embeddingModelProvider = embeddingModelProvider;
        this.properties = properties;
        this.environment = environment;
    }

    public boolean isEnabled() {
        return embeddingModelProvider.getIfAvailable() != null;
    }

    public String activeModelId() {
        EmbeddingModel model = embeddingModelProvider.getIfAvailable();
        if (model == null) {
            return null;
        }
        String provider = detectProvider(model);
        String modelName = detectModelName(provider, model);
        return provider + ":" + modelName;
    }

    public float[] embedQuery(String query) {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        EmbeddingModel model = requireEnabledModel();
        String formatted = resolveQueryPrefix() + query.strip();
        return callInBatches(model, List.of(formatted)).get(0);
    }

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

        for (int start = 0; start < texts.size(); start += batchSize) {
            int end = Math.min(start + batchSize, texts.size());
            List<String> batch = texts.subList(start, end);

            EmbeddingResponse response = model.call(new EmbeddingRequest(batch, options));
            if (response == null || response.getResults() == null) {
                throw new IllegalStateException("EmbeddingModel returned null response");
            }
            List<Embedding> results = response.getResults();
            if (results.size() != batch.size()) {
                throw new IllegalStateException(
                        "Expected " + batch.size() + " embeddings but received " + results.size()
                );
            }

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
                for (int i = 0; i < results.size(); i++) {
                    ordered[i] = validateVector(results.get(i).getOutput(), expectedDimensions);
                }
            }
            Collections.addAll(allVectors, ordered);
        }

        return allVectors;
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
        int queryIdx = trimmed.indexOf('?');
        if (queryIdx >= 0) {
            trimmed = trimmed.substring(0, queryIdx);
        }
        if (trimmed.contains("huggingface.co/")) {
            int hfIdx = trimmed.indexOf("huggingface.co/");
            String afterHf = trimmed.substring(hfIdx + "huggingface.co/".length());
            String[] parts = afterHf.split("/");
            if (parts.length >= 2) {
                return parts[1];
            }
        }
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
