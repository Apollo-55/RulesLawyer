package io.github.apollo55.ruleslawyer.rulebook.service;

/**
 * Thrown when a requested rule chunk ID does not exist within the given rulebook.
 */
public class RuleChunkNotFoundException extends RuntimeException {

    /**
     * Creates an exception for the missing rule chunk.
     *
     * @param rulebookId identifier of the parent rulebook
     * @param chunkId    identifier of the chunk that could not be found
     */
    public RuleChunkNotFoundException(Long rulebookId, Long chunkId) {
        super("Chunk not found: rulebookId=" + rulebookId + ", chunkId=" + chunkId);
    }
}
