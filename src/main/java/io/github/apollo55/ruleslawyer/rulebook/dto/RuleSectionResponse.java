package io.github.apollo55.ruleslawyer.rulebook.dto;

/**
 * Assembled section content response for a rulebook section (optionally including its subsections),
 * paginated at chunk boundaries when content exceeds {@code maxChars}.
 *
 * @param rulebookId       identifier of the owning rulebook
 * @param rulebookTitle    display title of the owning rulebook
 * @param sectionId        unique identifier of the requested section
 * @param level            ATX heading depth ({@code 1}–{@code 6}), or {@code 1} for preamble/fallback sections
 * @param title            section heading title
 * @param sectionPath      hierarchical {@code " > "}-joined heading path of the section
 * @param startPage        1-based earliest page number across the section span, or {@code null} if unknown
 * @param endPage          1-based latest page number across the section span, or {@code null} if unknown
 * @param totalChunks      total number of chunks belonging to the section span
 * @param returnedChunks   number of chunks included in {@code content}
 * @param offsetChunks     0-based chunk offset from which {@code content} starts
 * @param truncated        {@code true} when more chunks remain after this response
 * @param nextOffsetChunks chunk offset to pass for the next page, or {@code null} when not truncated
 * @param content          concatenated text content of the chunks returned in this page
 */
public record RuleSectionResponse(
        Long rulebookId,
        String rulebookTitle,
        Long sectionId,
        int level,
        String title,
        String sectionPath,
        Integer startPage,
        Integer endPage,
        int totalChunks,
        int returnedChunks,
        int offsetChunks,
        boolean truncated,
        Integer nextOffsetChunks,
        String content
) {}
