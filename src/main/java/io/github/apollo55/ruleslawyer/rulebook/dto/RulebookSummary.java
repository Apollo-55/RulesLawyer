package io.github.apollo55.ruleslawyer.rulebook.dto;

import io.github.apollo55.ruleslawyer.rulebook.domain.Rulebook;

import java.time.Instant;

public record RulebookSummary(
        Long id,
        String title,
        String gameSystem,
        int pageCount,
        String embeddingModel,
        Instant createdAt
) {
    public static RulebookSummary from(Rulebook rulebook) {
        return new RulebookSummary(
                rulebook.getId(),
                rulebook.getTitle(),
                rulebook.getGameSystem(),
                rulebook.getPageCount(),
                rulebook.getEmbeddingModel(),
                rulebook.getCreatedAt()
        );
    }
}
