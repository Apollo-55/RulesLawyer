package io.github.apollo55.ruleslawyer.rulebook.dto;

import java.util.List;

/**
 * Detailed view of a single rulebook chunk along with optional surrounding context chunks.
 *
 * @param rulebookId    identifier of the owning rulebook
 * @param rulebookTitle display title of the owning rulebook
 * @param chunkId       unique identifier of the requested chunk
 * @param chunkIndex    0-based document-wide index of the chunk
 * @param sectionId     identifier of the enclosing section, or {@code null} if unassociated
 * @param sectionTitle  title of the enclosing section
 * @param sectionPath   hierarchical {@code " > "}-joined heading path of the enclosing section
 * @param pageNumber    1-based starting page number of the chunk, or {@code null} if unknown
 * @param content       chunk text content
 * @param before        ordered list of preceding context chunks, empty if none requested or available
 * @param after         ordered list of following context chunks, empty if none requested or available
 */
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
