package io.github.apollo55.ruleslawyer.rulebook.service;

/**
 * Thrown when an operation targets a rulebook ID that does not exist.
 */
public class RulebookNotFoundException extends RuntimeException {

    private final Long rulebookId;

    /**
     * Creates an exception for the missing rulebook identifier.
     *
     * @param rulebookId identifier of the rulebook that could not be found
     */
    public RulebookNotFoundException(Long rulebookId) {
        super("Rulebook not found: " + rulebookId);
        this.rulebookId = rulebookId;
    }

    public Long getRulebookId() {
        return rulebookId;
    }
}
