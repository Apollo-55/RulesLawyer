package io.github.apollo55.ruleslawyer.rulebook.service;

import io.github.apollo55.ruleslawyer.rulebook.service.ChunkEmbeddingService.ChunkEmbeddingInput;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.env.MockEnvironment;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChunkEmbeddingServiceTest {

    @Test
    void reportsDisabledWhenNoEmbeddingModelBeanExists() {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        ObjectProvider<EmbeddingModel> provider = beanFactory.getBeanProvider(EmbeddingModel.class);
        ChunkEmbeddingService service = new ChunkEmbeddingService(provider, new EmbeddingProperties(), new MockEnvironment());

        assertThat(service.isEnabled()).isFalse();
        assertThat(service.activeModelId()).isNull();
        assertThatThrownBy(() -> service.embedQuery("fireball"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not enabled");
        assertThatThrownBy(() -> service.embedChunks(List.of(new ChunkEmbeddingInput(1L, "Spells", "Boom"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not enabled");
    }

    @Test
    void autoAppliesE5PrefixesForTransformersModelAndFormatsChunkInputs() {
        List<List<String>> recordedBatches = new ArrayList<>();
        EmbeddingModel stubModel = recordingModel(384, recordedBatches);

        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.ai.model.embedding", "transformers")
                .withProperty("spring.ai.embedding.transformer.onnx.model-uri",
                        "https://huggingface.co/Xenova/multilingual-e5-small/resolve/main/onnx/model.onnx");

        ChunkEmbeddingService service = new ChunkEmbeddingService(
                providerOf(stubModel),
                new EmbeddingProperties(),
                env
        );

        assertThat(service.isEnabled()).isTrue();
        assertThat(service.activeModelId()).isEqualTo("transformers:multilingual-e5-small");

        float[] queryVec = service.embedQuery("  falling damage  ");
        assertThat(queryVec).hasSize(384);

        List<float[]> chunkVecs = service.embedChunks(List.of(
                new ChunkEmbeddingInput(10L, "Combat > Hazards > Falling", "Take 1d6 bludgeoning per 10 feet."),
                new ChunkEmbeddingInput(11L, " ", "No section path text.")
        ));
        assertThat(chunkVecs).hasSize(2);
        assertThat(chunkVecs.get(0)).hasSize(384);

        assertThat(recordedBatches).containsExactly(
                List.of("query: falling damage"),
                List.of(
                        "passage: Section: Combat > Hazards > Falling\n\nTake 1d6 bludgeoning per 10 feet.",
                        "passage: No section path text."
                )
        );
    }

    @Test
    void respectsExplicitPrefixOverridesEvenForTransformersE5() {
        List<List<String>> recordedBatches = new ArrayList<>();
        EmbeddingModel stubModel = recordingModel(384, recordedBatches);

        EmbeddingProperties props = new EmbeddingProperties();
        props.setQueryPrefix("");
        props.setDocumentPrefix("doc: ");

        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.ai.model.embedding", "transformers");

        ChunkEmbeddingService service = new ChunkEmbeddingService(providerOf(stubModel), props, env);

        service.embedQuery("grappling");
        service.embedChunks(List.of(new ChunkEmbeddingInput(1L, "Combat > Grappling", "Grab a creature.")));

        assertThat(recordedBatches).containsExactly(
                List.of("grappling"),
                List.of("doc: Section: Combat > Grappling\n\nGrab a creature.")
        );
    }

    @Test
    void doesNotApplyE5PrefixesForOpenAiOrGoogleGenAi() {
        List<List<String>> openAiBatches = new ArrayList<>();
        MockEnvironment openAiEnv = new MockEnvironment()
                .withProperty("spring.ai.model.embedding", "openai")
                .withProperty("spring.ai.openai.embedding.options.model", "text-embedding-3-small");

        ChunkEmbeddingService openAiService = new ChunkEmbeddingService(
                providerOf(recordingModel(384, openAiBatches)),
                new EmbeddingProperties(),
                openAiEnv
        );

        assertThat(openAiService.activeModelId()).isEqualTo("openai:text-embedding-3-small");
        openAiService.embedQuery("fireball");
        openAiService.embedChunks(List.of(new ChunkEmbeddingInput(1L, "Spells", "8d6 fire damage.")));

        assertThat(openAiBatches).containsExactly(
                List.of("fireball"),
                List.of("Section: Spells\n\n8d6 fire damage.")
        );

        MockEnvironment geminiEnv = new MockEnvironment()
                .withProperty("spring.ai.model.embedding", "google-genai")
                .withProperty("spring.ai.google.genai.embedding.text.options.model", "gemini-embedding-001");

        ChunkEmbeddingService geminiService = new ChunkEmbeddingService(
                providerOf(recordingModel(384, new ArrayList<>())),
                new EmbeddingProperties(),
                geminiEnv
        );
        assertThat(geminiService.activeModelId()).isEqualTo("google-genai:gemini-embedding-001");
    }

    @Test
    void batchesByConfiguredBatchSizeAndPreservesIndexOrdering() {
        List<List<String>> recordedBatches = new ArrayList<>();
        AtomicInteger counter = new AtomicInteger();

        EmbeddingModel reversingModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                List<String> instructions = request.getInstructions();
                recordedBatches.add(List.copyOf(instructions));
                List<Embedding> reversed = new ArrayList<>();
                for (int i = instructions.size() - 1; i >= 0; i--) {
                    float[] vec = new float[384];
                    vec[0] = instructions.get(i).hashCode();
                    vec[1] = counter.incrementAndGet();
                    reversed.add(new Embedding(vec, i));
                }
                return new EmbeddingResponse(reversed);
            }

            @Override
            public float[] embed(Document document) {
                return new float[384];
            }
        };

        EmbeddingProperties props = new EmbeddingProperties();
        props.setBatchSize(2);

        ChunkEmbeddingService service = new ChunkEmbeddingService(providerOf(reversingModel), props, new MockEnvironment());

        List<ChunkEmbeddingInput> inputs = List.of(
                new ChunkEmbeddingInput(1L, "S1", "one"),
                new ChunkEmbeddingInput(2L, "S2", "two"),
                new ChunkEmbeddingInput(3L, "S3", "three"),
                new ChunkEmbeddingInput(4L, "S4", "four"),
                new ChunkEmbeddingInput(5L, "S5", "five")
        );

        List<float[]> result = service.embedChunks(inputs);

        assertThat(recordedBatches).hasSize(3);
        assertThat(recordedBatches.get(0)).hasSize(2);
        assertThat(recordedBatches.get(1)).hasSize(2);
        assertThat(recordedBatches.get(2)).hasSize(1);
        assertThat(result).hasSize(5);
        assertThat(result.get(0)[0]).isEqualTo("Section: S1\n\none".hashCode());
        assertThat(result.get(1)[0]).isEqualTo("Section: S2\n\ntwo".hashCode());
        assertThat(result.get(4)[0]).isEqualTo("Section: S5\n\nfive".hashCode());
    }

    @Test
    void supportsOneBasedEmbeddingIndicesLikeTransformersEmbeddingModel() {
        EmbeddingModel oneBasedModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                List<String> instructions = request.getInstructions();
                List<Embedding> embeddings = new ArrayList<>(instructions.size());
                for (int i = instructions.size() - 1; i >= 0; i--) {
                    float[] vec = new float[384];
                    vec[0] = instructions.get(i).hashCode();
                    embeddings.add(new Embedding(vec, i + 1));
                }
                return new EmbeddingResponse(embeddings);
            }

            @Override
            public float[] embed(Document document) {
                return new float[384];
            }
        };

        EmbeddingProperties props = new EmbeddingProperties();
        props.setBatchSize(2);
        ChunkEmbeddingService service = new ChunkEmbeddingService(providerOf(oneBasedModel), props, new MockEnvironment());

        float[] queryVec = service.embedQuery("falling");
        assertThat(queryVec[0]).isEqualTo("falling".hashCode());

        List<float[]> chunkVecs = service.embedChunks(List.of(
                new ChunkEmbeddingInput(1L, "S1", "one"),
                new ChunkEmbeddingInput(2L, "S2", "two"),
                new ChunkEmbeddingInput(3L, "S3", "three")
        ));
        assertThat(chunkVecs).hasSize(3);
        assertThat(chunkVecs.get(0)[0]).isEqualTo("Section: S1\n\none".hashCode());
        assertThat(chunkVecs.get(1)[0]).isEqualTo("Section: S2\n\ntwo".hashCode());
        assertThat(chunkVecs.get(2)[0]).isEqualTo("Section: S3\n\nthree".hashCode());
    }

    @Test
    void rejectsWrongDimensionsAndBlankQueries() {
        EmbeddingModel wrongDimModel = recordingModel(128, new ArrayList<>());
        ChunkEmbeddingService service = new ChunkEmbeddingService(
                providerOf(wrongDimModel),
                new EmbeddingProperties(),
                new MockEnvironment()
        );

        assertThatThrownBy(() -> service.embedQuery("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("blank");

        assertThatThrownBy(() -> service.embedQuery("valid"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("384")
                .hasMessageContaining("128");

        assertThat(service.embedChunks(List.of())).isEmpty();
    }

    @Test
    void retriesGeminiRateLimitWithParsedRetryDelayHintAndBuffer() {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        EmbeddingModel flakyModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                int attempt = calls.incrementAndGet();
                if (attempt == 1) {
                    throw new RuntimeException(
                            "429 RESOURCE_EXHAUSTED: Embed content requests per minute limit exceeded on Tier 1. "
                                    + "{\"retryDelay\": \"6s\"}"
                    );
                }
                if (attempt == 2) {
                    throw new RuntimeException(
                            "Wrapper failure",
                            new IllegalStateException(
                                    "RESOURCE_EXHAUSTED: Quota exceeded. {\"retryDelay\":\"6s\"}. Please retry in 6.117447304s."
                            )
                    );
                }
                return constantResponse(request.getInstructions().size(), 384);
            }

            @Override
            public float[] embed(Document document) {
                return new float[384];
            }
        };

        EmbeddingProperties props = new EmbeddingProperties();
        ChunkEmbeddingService service = new ChunkEmbeddingService(
                providerOf(flakyModel),
                props,
                new MockEnvironment(),
                sleeps::add
        );

        List<float[]> result = service.embedChunks(List.of(new ChunkEmbeddingInput(1L, "Rules", "Text")));

        assertThat(result).hasSize(1);
        assertThat(calls.get()).isEqualTo(3);
        assertThat(sleeps).containsExactly(7000L, 8000L);
    }

    @Test
    void retriesRateLimitWithoutHintUsingExponentialBackoffCappedAtMaxDelay() {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        EmbeddingModel rateLimitedModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                if (calls.incrementAndGet() <= 4) {
                    throw new RuntimeException("Too Many Requests: rate limit hit");
                }
                return constantResponse(request.getInstructions().size(), 384);
            }

            @Override
            public float[] embed(Document document) {
                return new float[384];
            }
        };

        EmbeddingProperties props = new EmbeddingProperties();
        props.setMaxRetries(5);
        props.setInitialRetryDelayMs(2000L);
        props.setMaxRetryDelayMs(5000L);

        ChunkEmbeddingService service = new ChunkEmbeddingService(
                providerOf(rateLimitedModel),
                props,
                new MockEnvironment(),
                sleeps::add
        );

        float[] vec = service.embedQuery("initiative");

        assertThat(vec).hasSize(384);
        assertThat(calls.get()).isEqualTo(5);
        assertThat(sleeps).containsExactly(2000L, 4000L, 5000L, 5000L);
    }

    @Test
    void rethrowsOriginalExceptionWhenMaxRetriesExhausted() {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        RuntimeException original = new RuntimeException("HTTP 429 rate_limit exceeded");

        EmbeddingModel alwaysLimitedModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                calls.incrementAndGet();
                throw original;
            }

            @Override
            public float[] embed(Document document) {
                return new float[384];
            }
        };

        EmbeddingProperties props = new EmbeddingProperties();
        props.setMaxRetries(2);
        props.setInitialRetryDelayMs(1000L);
        props.setMaxRetryDelayMs(10_000L);

        ChunkEmbeddingService service = new ChunkEmbeddingService(
                providerOf(alwaysLimitedModel),
                props,
                new MockEnvironment(),
                sleeps::add
        );

        assertThatThrownBy(() -> service.embedQuery("grapple"))
                .isSameAs(original);
        assertThat(calls.get()).isEqualTo(3);
        assertThat(sleeps).containsExactly(1000L, 2000L);
    }

    @Test
    void failsImmediatelyWithoutRetryOnNonRateLimitErrors() {
        AtomicInteger calls = new AtomicInteger();
        List<Long> sleeps = new ArrayList<>();
        IllegalStateException failure = new IllegalStateException("Invalid API key");

        EmbeddingModel failingModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                calls.incrementAndGet();
                throw failure;
            }

            @Override
            public float[] embed(Document document) {
                return new float[384];
            }
        };

        ChunkEmbeddingService service = new ChunkEmbeddingService(
                providerOf(failingModel),
                new EmbeddingProperties(),
                new MockEnvironment(),
                sleeps::add
        );

        assertThatThrownBy(() -> service.embedQuery("spells"))
                .isSameAs(failure);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void sleepsBetweenBatchesWhenBatchDelayIsConfigured() {
        List<List<String>> recordedBatches = new ArrayList<>();
        List<Long> sleeps = new ArrayList<>();

        EmbeddingProperties props = new EmbeddingProperties();
        props.setBatchSize(2);
        props.setBatchDelayMs(250L);

        ChunkEmbeddingService service = new ChunkEmbeddingService(
                providerOf(recordingModel(384, recordedBatches)),
                props,
                new MockEnvironment(),
                sleeps::add
        );

        List<float[]> result = service.embedChunks(List.of(
                new ChunkEmbeddingInput(1L, "S1", "one"),
                new ChunkEmbeddingInput(2L, "S2", "two"),
                new ChunkEmbeddingInput(3L, "S3", "three"),
                new ChunkEmbeddingInput(4L, "S4", "four"),
                new ChunkEmbeddingInput(5L, "S5", "five")
        ));

        assertThat(result).hasSize(5);
        assertThat(recordedBatches).hasSize(3);
        assertThat(sleeps).containsExactly(250L, 250L);
    }

    @Test
    void clampsParsedRetryDelayAndRestoresInterruptStatus() {
        List<Long> sleeps = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        EmbeddingModel highHintModel = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                if (calls.incrementAndGet() == 1) {
                    throw new RuntimeException("429 RESOURCE_EXHAUSTED: Please retry in 120s.");
                }
                return constantResponse(request.getInstructions().size(), 384);
            }

            @Override
            public float[] embed(Document document) {
                return new float[384];
            }
        };

        EmbeddingProperties props = new EmbeddingProperties();
        props.setMaxRetryDelayMs(10_000L);
        ChunkEmbeddingService clampedService = new ChunkEmbeddingService(
                providerOf(highHintModel),
                props,
                new MockEnvironment(),
                sleeps::add
        );
        clampedService.embedQuery("stealth");
        assertThat(sleeps).containsExactly(10_000L);

        EmbeddingModel always429 = new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                throw new RuntimeException("429 Too Many Requests");
            }

            @Override
            public float[] embed(Document document) {
                return new float[384];
            }
        };
        ChunkEmbeddingService interruptingService = new ChunkEmbeddingService(
                providerOf(always429),
                new EmbeddingProperties(),
                new MockEnvironment(),
                millis -> {
                    throw new InterruptedException("stop");
                }
        );

        try {
            assertThatThrownBy(() -> interruptingService.embedQuery("stealth"))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("Interrupted");
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private EmbeddingResponse constantResponse(int count, int dims) {
        List<Embedding> embeddings = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            float[] vec = new float[dims];
            vec[0] = 1.0f;
            embeddings.add(new Embedding(vec, i));
        }
        return new EmbeddingResponse(embeddings);
    }

    private ObjectProvider<EmbeddingModel> providerOf(EmbeddingModel model) {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        beanFactory.addBean("embeddingModel", model);
        return beanFactory.getBeanProvider(EmbeddingModel.class);
    }

    private EmbeddingModel recordingModel(int dims, List<List<String>> recordedBatches) {
        return new EmbeddingModel() {
            @Override
            public EmbeddingResponse call(EmbeddingRequest request) {
                List<String> instructions = request.getInstructions();
                recordedBatches.add(List.copyOf(instructions));
                List<Embedding> embeddings = new ArrayList<>(instructions.size());
                for (int i = 0; i < instructions.size(); i++) {
                    float[] vec = new float[dims];
                    vec[0] = 1.0f;
                    embeddings.add(new Embedding(vec, i));
                }
                return new EmbeddingResponse(embeddings);
            }

            @Override
            public float[] embed(Document document) {
                return new float[dims];
            }
        };
    }
}
