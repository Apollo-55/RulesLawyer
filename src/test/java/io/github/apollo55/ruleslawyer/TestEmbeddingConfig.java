package io.github.apollo55.ruleslawyer;

import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.embedding.EmbeddingResponseMetadata;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@TestConfiguration(proxyBeanMethods = false)
public class TestEmbeddingConfig {

    public static final int DIMENSIONS = 384;

    private static final Pattern NON_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final int BUCKET_RESERVED_DIMS = 32;

    private static final Map<String, Integer> SYNONYM_BUCKETS = Map.ofEntries(
            // Falling / Sturzschaden (DE <-> EN)
            Map.entry("sturz", 0),
            Map.entry("sturzschaden", 0),
            Map.entry("fall", 0),
            Map.entry("falling", 0),
            Map.entry("fell", 0),
            Map.entry("bludgeoning", 0),
            Map.entry("fallschaden", 0),
            Map.entry("stürzen", 0),
            Map.entry("stuerzen", 0),

            // Grappling / Ringen (DE <-> EN)
            Map.entry("grapple", 1),
            Map.entry("grappled", 1),
            Map.entry("grappling", 1),
            Map.entry("grab", 1),
            Map.entry("grabbing", 1),
            Map.entry("wrestle", 1),
            Map.entry("wrestling", 1),
            Map.entry("ringen", 1),
            Map.entry("packen", 1),
            Map.entry("greifen", 1),

            // Spellcasting / Fireball / Counterspell (DE <-> EN)
            Map.entry("fireball", 2),
            Map.entry("feuerball", 2),
            Map.entry("magic", 2),
            Map.entry("magie", 2),
            Map.entry("spell", 2),
            Map.entry("spells", 2),
            Map.entry("zauber", 2),
            Map.entry("counterspell", 2),
            Map.entry("gegenzauber", 2),
            Map.entry("casting", 2),
            Map.entry("cantrip", 2),

            // Stealth / Hiding (DE <-> EN)
            Map.entry("stealth", 3),
            Map.entry("hide", 3),
            Map.entry("hiding", 3),
            Map.entry("sneak", 3),
            Map.entry("schleichen", 3),
            Map.entry("verstecken", 3),
            Map.entry("invisible", 3),
            Map.entry("unsichtbar", 3),

            // Combat / Attack / Damage (DE <-> EN)
            Map.entry("attack", 4),
            Map.entry("angriff", 4),
            Map.entry("damage", 4),
            Map.entry("schaden", 4),
            Map.entry("weapon", 4),
            Map.entry("waffe", 4),
            Map.entry("initiative", 4),

            // Healing / Rest (DE <-> EN)
            Map.entry("heal", 5),
            Map.entry("healing", 5),
            Map.entry("heilung", 5),
            Map.entry("rest", 5),
            Map.entry("rast", 5),
            Map.entry("potion", 5),
            Map.entry("trank", 5),

            // Saving Throws (DE <-> EN)
            Map.entry("saving", 6),
            Map.entry("save", 6),
            Map.entry("rettungswurf", 6),
            Map.entry("dexterity", 6),
            Map.entry("geschicklichkeit", 6),
            Map.entry("constitution", 6),
            Map.entry("konstitution", 6),

            // Conditions (DE <-> EN)
            Map.entry("condition", 7),
            Map.entry("conditions", 7),
            Map.entry("zustand", 7),
            Map.entry("prone", 7),
            Map.entry("liegend", 7),
            Map.entry("stunned", 7),
            Map.entry("poisoned", 7)
    );

    @Bean
    @Primary
    public EmbeddingModel testEmbeddingModel() {
        return new DeterministicTestEmbeddingModel();
    }

    static final class DeterministicTestEmbeddingModel implements EmbeddingModel {

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            List<String> instructions = request.getInstructions();
            List<Embedding> embeddings = new ArrayList<>(instructions.size());
            for (int i = 0; i < instructions.size(); i++) {
                embeddings.add(new Embedding(embedText(instructions.get(i)), i));
            }
            EmbeddingResponseMetadata metadata = new EmbeddingResponseMetadata();
            metadata.setModel("test-deterministic-384");
            return new EmbeddingResponse(embeddings, metadata);
        }

        @Override
        public float[] embed(Document document) {
            return embedText(getEmbeddingContent(document));
        }

        @Override
        public int dimensions() {
            return DIMENSIONS;
        }

        private float[] embedText(String raw) {
            float[] vector = new float[DIMENSIONS];
            if (raw != null && !raw.isBlank()) {
                String normalized = raw.toLowerCase(Locale.ROOT).strip();
                if (normalized.startsWith("query: ")) {
                    normalized = normalized.substring("query: ".length());
                } else if (normalized.startsWith("passage: ")) {
                    normalized = normalized.substring("passage: ".length());
                }

                String[] tokens = NON_WORD.split(normalized);
                for (String token : tokens) {
                    if (token.isEmpty()) {
                        continue;
                    }
                    Integer bucket = resolveBucket(token);
                    if (bucket != null) {
                        int baseDim = bucket * 2;
                        vector[baseDim] += 4.0f;
                        vector[baseDim + 1] += 2.0f;
                    }
                    int tokenDim = BUCKET_RESERVED_DIMS
                            + Math.floorMod(token.hashCode(), DIMENSIONS - BUCKET_RESERVED_DIMS);
                    vector[tokenDim] += 0.35f;

                    if (token.length() >= 3) {
                        for (int i = 0; i <= token.length() - 3; i++) {
                            String trigram = token.substring(i, i + 3);
                            int triDim = BUCKET_RESERVED_DIMS
                                    + Math.floorMod(trigram.hashCode(), DIMENSIONS - BUCKET_RESERVED_DIMS);
                            vector[triDim] += 0.1f;
                        }
                    }
                }
            }

            double normSq = 0.0;
            for (float v : vector) {
                normSq += (double) v * v;
            }
            if (normSq == 0.0) {
                vector[0] = 1.0f;
                return vector;
            }
            float invNorm = (float) (1.0 / Math.sqrt(normSq));
            for (int i = 0; i < vector.length; i++) {
                vector[i] *= invNorm;
            }
            return vector;
        }

        private Integer resolveBucket(String token) {
            Integer direct = SYNONYM_BUCKETS.get(token);
            if (direct != null) {
                return direct;
            }
            if (token.startsWith("sturz") || token.startsWith("fall")) {
                return 0;
            }
            if (token.startsWith("grappl") || token.startsWith("wrestl")) {
                return 1;
            }
            if (token.startsWith("fireball") || token.startsWith("feuerball") || token.startsWith("counterspell")
                    || token.startsWith("gegenzauber")) {
                return 2;
            }
            return null;
        }
    }
}
