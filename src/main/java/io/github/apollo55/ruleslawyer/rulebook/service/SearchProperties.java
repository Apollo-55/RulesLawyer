package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties("ruleslawyer.search")
public class SearchProperties {

    private int rrfK = 60;
    private double ftsWeight = 1.0;
    private double vectorWeight = 1.2;
    private int candidateLimit = 60;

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
}
