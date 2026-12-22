package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Configuration properties bound under {@code ruleslawyer.search} for tuning hybrid rulebook search.
 */
@Component
@ConfigurationProperties("ruleslawyer.search")
public class SearchProperties {

    /** Smoothing constant ({@code k}) used in Reciprocal Rank Fusion: {@code weight / (k + rank)}. */
    private int rrfK = 60;

    /** Weight applied to the full-text keyword rank contribution in hybrid RRF scoring. */
    private double ftsWeight = 1.0;

    /** Weight applied to the vector similarity rank contribution in hybrid RRF scoring. */
    private double vectorWeight = 1.2;

    /** Maximum number of candidate chunks retrieved per branch (keyword and vector) before fusion. */
    private int candidateLimit = 60;

    /** Default PostgreSQL FTS language applied when importing a rulebook without an explicit language. */
    private String defaultFtsLanguage = "english";

    public int getRrfK() {
        return rrfK;
    }

    public void setRrfK(int rrfK) {
        this.rrfK = rrfK;
    }

    public double getFtsWeight() {
        return ftsWeight;
    }

    public void setFtsWeight(double ftsWeight) {
        this.ftsWeight = ftsWeight;
    }

    public double getVectorWeight() {
        return vectorWeight;
    }

    public void setVectorWeight(double vectorWeight) {
        this.vectorWeight = vectorWeight;
    }

    public int getCandidateLimit() {
        return candidateLimit;
    }

    public void setCandidateLimit(int candidateLimit) {
        this.candidateLimit = candidateLimit;
    }

    public String getDefaultFtsLanguage() {
        return defaultFtsLanguage;
    }

    public void setDefaultFtsLanguage(String defaultFtsLanguage) {
        this.defaultFtsLanguage = defaultFtsLanguage;
    }

    /**
     * Resolves the configured {@link #defaultFtsLanguage} into an {@link FtsLanguage},
     * defaulting to {@link FtsLanguage#ENGLISH} when blank.
     *
     * @return validated default {@link FtsLanguage}
     */
    public FtsLanguage resolveDefaultFtsLanguage() {
        return FtsLanguage.resolveOrDefault(defaultFtsLanguage, FtsLanguage.ENGLISH);
    }
}
