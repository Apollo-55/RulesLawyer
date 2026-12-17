package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Splits plain text, Markdown documents, or pre-segmented paged blocks into size-bounded chunks.
 *
 * <p>Blocks are packed greedily into chunks separated by blank lines ({@code "\n\n"}) up to the
 * configured character limit. Blocks that individually exceed the limit are split at natural
 * boundaries: line breaks first for Markdown tables and fenced code blocks, and sentence
 * boundaries, line breaks, spaces, or a hard character cut otherwise.
 */
@Service
public class TextChunker {

    /** Default maximum character length of a generated chunk when no explicit limit is given. */
    public static final int DEFAULT_MAX_CHARS = 900;
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^#{1,6}\\s+(.+)$");

    /**
     * A text chunk paired with the active Markdown heading title, if any.
     *
     * @param sectionTitle active ATX heading title when this chunk was created, or {@code null}
     * @param content      chunk text content
     */
    public record TextChunk(String sectionTitle, String content) {}

    /**
     * An input text block annotated with the page number on which it starts.
     *
     * @param pageNumber 1-based page number of the block, or {@code null} if unknown
     * @param content    raw block text
     */
    public record PagedBlock(Integer pageNumber, String content) {}

    /**
     * An output chunk annotated with the earliest known page number among its merged blocks.
     *
     * @param pageNumber 1-based starting page number of the chunk, or {@code null} if unknown
     * @param content    chunk text content
     */
    public record PagedChunk(Integer pageNumber, String content) {}

    /**
     * Splits plain text into chunks using {@link #DEFAULT_MAX_CHARS} as the maximum chunk length.
     *
     * @param text plain text to chunk; may be {@code null} or blank
     * @return ordered list of chunk strings, or an empty list if {@code text} is blank
     * @see #chunk(String, int)
     */
    public List<String> chunk(String text) {
        return chunk(text, DEFAULT_MAX_CHARS);
    }

    /**
     * Splits plain text into chunks of at most {@code maxChars} characters without heading tracking.
     *
     * @param text     plain text to chunk; returns an empty list if {@code null} or blank
     * @param maxChars maximum number of characters per chunk; must be positive for non-blank input
     * @return ordered list of chunk strings
     * @throws IllegalArgumentException if {@code text} is non-blank and {@code maxChars <= 0}
     */
    public List<String> chunk(String text, int maxChars) {
        return chunkBlocks(text, null, maxChars, false).stream()
                .map(TextChunk::content)
                .toList();
    }

    /**
     * Splits Markdown text into section-aware chunks using {@link #DEFAULT_MAX_CHARS}.
     *
     * @param markdown            Markdown text to chunk; may be {@code null} or blank
     * @param initialSectionTitle section title applied before the first Markdown heading, or {@code null}
     * @return ordered list of {@link TextChunk}s, or an empty list if {@code markdown} is blank
     * @see #chunkMarkdown(String, String, int)
     */
    public List<TextChunk> chunkMarkdown(String markdown, String initialSectionTitle) {
        return chunkMarkdown(markdown, initialSectionTitle, DEFAULT_MAX_CHARS);
    }

    /**
     * Splits Markdown text into section-aware chunks of at most {@code maxChars} characters.
     *
     * <p>Whenever a paragraph block starts with an ATX heading ({@code #}–{@code ######}), the
     * current chunk is flushed and subsequent chunks inherit that heading as their section title.
     *
     * @param markdown            Markdown text to chunk; returns an empty list if {@code null} or blank
     * @param initialSectionTitle section title applied before the first heading, or {@code null}
     * @param maxChars            maximum number of characters per chunk; must be positive for non-blank input
     * @return ordered list of {@link TextChunk}s
     * @throws IllegalArgumentException if {@code markdown} is non-blank and {@code maxChars <= 0}
     */
    public List<TextChunk> chunkMarkdown(String markdown, String initialSectionTitle, int maxChars) {
        return chunkBlocks(markdown, initialSectionTitle, maxChars, true);
    }

    /**
     * Merges pre-segmented {@link PagedBlock}s into {@link PagedChunk}s of at most {@code maxChars}
     * characters while preserving the earliest known page number for each chunk.
     *
     * @param blocks   ordered list of paged text blocks; blank blocks are skipped
     * @param maxChars maximum number of characters per chunk; must be positive
     * @return ordered list of {@link PagedChunk}s, or an empty list if {@code blocks} is {@code null} or empty
     * @throws IllegalArgumentException if {@code maxChars <= 0}
     */
    public List<PagedChunk> chunkPagedBlocks(List<PagedBlock> blocks, int maxChars) {
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }
        if (blocks == null || blocks.isEmpty()) {
            return List.of();
        }

        List<PagedChunk> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        Integer currentChunkPage = null;

        for (PagedBlock raw : blocks) {
            if (raw.content() == null || raw.content().isBlank()) {
                continue;
            }
            String block = raw.content().strip();
            Integer blockPage = raw.pageNumber();

            // Break single blocks that already exceed maxChars before greedy packing.
            List<String> pieces = block.length() > maxChars
                    ? splitOversizedBlock(block, maxChars)
                    : List.of(block);

            for (String piece : pieces) {
                // Account for the "\n\n" separator (2 chars) when appending to an existing chunk.
                int separatorLen = current.isEmpty() ? 0 : 2;
                if (current.length() + separatorLen + piece.length() > maxChars) {
                    flushPaged(current, currentChunkPage, chunks);
                    currentChunkPage = null;
                }
                // Keep the first non-null page number seen for this chunk (backfill if an earlier block had no page).
                if (current.isEmpty()) {
                    currentChunkPage = blockPage;
                } else {
                    if (currentChunkPage == null) {
                        currentChunkPage = blockPage;
                    }
                    current.append("\n\n");
                }
                current.append(piece);
            }
        }

        flushPaged(current, currentChunkPage, chunks);
        return chunks;
    }

    /**
     * Core block-packing implementation shared by {@link #chunk} and {@link #chunkMarkdown}.
     */
    private List<TextChunk> chunkBlocks(
            String text,
            String initialSectionTitle,
            int maxChars,
            boolean parseHeadings
    ) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }

        String normalized = text.strip();
        String activeSection = (initialSectionTitle == null || initialSectionTitle.isBlank())
                ? null
                : initialSectionTitle.strip();

        // Split on one or more blank lines to form logical paragraph/Markdown blocks.
        String[] blocks = normalized.split("\\R{2,}");
        List<TextChunk> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String rawBlock : blocks) {
            String block = rawBlock.strip();
            if (block.isEmpty()) {
                continue;
            }

            if (parseHeadings) {
                String headingTitle = extractHeadingTitle(block);
                if (headingTitle != null) {
                    // Flush the previous section before switching activeSection so each heading starts a new chunk.
                    flush(current, activeSection, chunks);
                    activeSection = headingTitle;
                }
            }

            List<String> pieces = block.length() > maxChars
                    ? splitOversizedBlock(block, maxChars)
                    : List.of(block);

            // Pack pieces greedily into the current buffer, accounting for the 2-char "\n\n" separator.
            for (String piece : pieces) {
                int separatorLen = current.isEmpty() ? 0 : 2;
                if (current.length() + separatorLen + piece.length() > maxChars) {
                    flush(current, activeSection, chunks);
                }
                if (!current.isEmpty()) {
                    current.append("\n\n");
                }
                current.append(piece);
            }
        }

        flush(current, activeSection, chunks);
        return chunks;
    }

    private String extractHeadingTitle(String block) {
        int newlineIdx = block.indexOf('\n');
        String firstLine = (newlineIdx >= 0 ? block.substring(0, newlineIdx) : block).strip();
        Matcher matcher = MARKDOWN_HEADING.matcher(firstLine);
        if (matcher.matches()) {
            String title = matcher.group(1).strip();
            return title.isEmpty() ? null : title;
        }
        return null;
    }

    /**
     * Splits a single block longer than {@code maxChars} into trimmed pieces using a sliding window.
     */
    private List<String> splitOversizedBlock(String block, int maxChars) {
        // Tables and fenced code blocks prefer line boundaries so rows/code lines stay intact.
        boolean lineOriented = isLineOrientedBlock(block);
        List<String> pieces = new ArrayList<>();
        int start = 0;
        while (start < block.length()) {
            int end = Math.min(start + maxChars, block.length());
            // Unless we reached the end of the block, backtrack to a clean boundary within (start, end].
            if (end < block.length()) {
                int splitAt = findSplitPoint(block, start, end, lineOriented);
                if (splitAt > start) {
                    end = splitAt;
                }
            }
            String piece = block.substring(start, end).strip();
            if (!piece.isEmpty()) {
                pieces.add(piece);
            }
            start = end;
            // Skip trailing whitespace at the split point so the next piece starts cleanly.
            while (start < block.length() && Character.isWhitespace(block.charAt(start))) {
                start++;
            }
        }
        return pieces;
    }

    private boolean isLineOrientedBlock(String block) {
        String trimmed = block.stripLeading();
        return trimmed.startsWith("|") || trimmed.startsWith("```") || trimmed.startsWith("~~~");
    }

    /**
     * Chooses the rightmost clean split index in {@code (start, end]} using a fallback priority:
     * newline first (for line-oriented blocks), then sentence boundary, newline, space, and
     * finally a hard cut at {@code end}.
     */
    private int findSplitPoint(String text, int start, int end, boolean lineOriented) {
        // 1. Line-oriented blocks (tables, code fences): split at a line break first.
        if (lineOriented) {
            int newline = text.lastIndexOf('\n', end);
            if (newline > start) {
                return newline;
            }
        }
        // 2. Prose fallback: prefer ending at a complete sentence.
        int sentenceSplit = findLatestSentenceBoundary(text, start, end);
        if (sentenceSplit > start) {
            return sentenceSplit;
        }
        // 3. Otherwise split at a line break, then a word space, then hard-cut at end.
        int newline = text.lastIndexOf('\n', end);
        if (newline > start) {
            return newline;
        }
        int space = text.lastIndexOf(' ', end);
        if (space > start) {
            return space;
        }
        return end;
    }

    /**
     * Scans backward within {@code (start, end]} for sentence-ending punctuation ({@code .}, {@code ?}, {@code !})
     * followed by whitespace, returning the exclusive end index (keeping the punctuation).
     * Returns {@code -1} if none is found.
     */
    private int findLatestSentenceBoundary(String text, int start, int end) {
        // Cap at text.length() - 2 so checking text.charAt(i + 1) for trailing whitespace stays in bounds.
        int searchFrom = Math.min(end - 1, text.length() - 2);
        for (int i = searchFrom; i > start; i--) {
            char ch = text.charAt(i);
            if ((ch == '.' || ch == '?' || ch == '!') && Character.isWhitespace(text.charAt(i + 1))) {
                // Return i + 1 (exclusive) so the punctuation stays at the end of the current piece.
                return i + 1;
            }
        }
        return -1;
    }

    private void flush(StringBuilder current, String sectionTitle, List<TextChunk> chunks) {
        if (!current.isEmpty()) {
            chunks.add(new TextChunk(sectionTitle, current.toString()));
            current.setLength(0);
        }
    }

    private void flushPaged(StringBuilder current, Integer pageNumber, List<PagedChunk> chunks) {
        if (!current.isEmpty()) {
            chunks.add(new PagedChunk(pageNumber, current.toString()));
            current.setLength(0);
        }
    }
}
