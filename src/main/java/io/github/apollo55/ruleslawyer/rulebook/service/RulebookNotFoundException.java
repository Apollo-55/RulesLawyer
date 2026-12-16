package io.github.apollo55.ruleslawyer.rulebook.service;

public class RulebookNotFoundException extends RuntimeException {

    private final Long rulebookId;

    public RulebookNotFoundException(Long rulebookId) {
        super("Rulebook not found: " + rulebookId);
        this.rulebookId = rulebookId;
    }

    public Long getRulebookId() {
        return rulebookId;
    }
}
