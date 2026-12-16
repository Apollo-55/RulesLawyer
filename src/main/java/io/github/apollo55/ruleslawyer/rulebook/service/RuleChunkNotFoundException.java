package io.github.apollo55.ruleslawyer.rulebook.service;

public class RuleChunkNotFoundException extends RuntimeException {

    public RuleChunkNotFoundException(Long rulebookId, Long chunkId) {
        super("Chunk not found: rulebookId=" + rulebookId + ", chunkId=" + chunkId);
    }
}
