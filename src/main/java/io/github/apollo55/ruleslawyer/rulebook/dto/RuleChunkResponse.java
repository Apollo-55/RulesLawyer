package io.github.apollo55.ruleslawyer.rulebook.dto;

import java.util.List;

public record RuleChunkResponse(
        Long rulebookId,
        String rulebookTitle,
        Long chunkId,
        int chunkIndex,
        Long sectionId,
        String sectionTitle,
        String sectionPath,
        Integer pageNumber,
        String content,
        List<RuleChunkContextItem> before,
        List<RuleChunkContextItem> after
) {}
