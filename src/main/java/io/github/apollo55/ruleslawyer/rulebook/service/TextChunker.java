package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class TextChunker {

    public static final int DEFAULT_MAX_CHARS = 900;
    private static final Pattern MARKDOWN_HEADING = Pattern.compile("^#{1,6}\\s+(.+)$");

    public record TextChunk(String sectionTitle, String content) {}

    public record PagedBlock(Integer pageNumber, String content) {}

    public record PagedChunk(Integer pageNumber, String content) {}

    public List<String> chunk(String text) {
        return chunk(text, DEFAULT_MAX_CHARS);
    }

    public List<String> chunk(String text, int maxChars) {
        return chunkBlocks(text, null, maxChars, false).stream()
                .map(TextChunk::content)
                .toList();
    }

    public List<TextChunk> chunkMarkdown(String markdown, String initialSectionTitle) {
        return chunkMarkdown(markdown, initialSectionTitle, DEFAULT_MAX_CHARS);
    }

    public List<TextChunk> chunkMarkdown(String markdown, String initialSectionTitle, int maxChars) {
        return chunkBlocks(markdown, initialSectionTitle, maxChars, true);
    }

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

            List<String> pieces = block.length() > maxChars
                    ? splitOversizedBlock(block, maxChars)
                    : List.of(block);

            for (String piece : pieces) {
                int separatorLen = current.isEmpty() ? 0 : 2;
                if (current.length() + separatorLen + piece.length() > maxChars) {
                    flushPaged(current, currentChunkPage, chunks);
                    currentChunkPage = null;
                }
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
                    flush(current, activeSection, chunks);
                    activeSection = headingTitle;
                }
            }

            List<String> pieces = block.length() > maxChars
                    ? splitOversizedBlock(block, maxChars)
                    : List.of(block);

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

    private List<String> splitOversizedBlock(String block, int maxChars) {
        boolean lineOriented = isLineOrientedBlock(block);
        List<String> pieces = new ArrayList<>();
        int start = 0;
        while (start < block.length()) {
            int end = Math.min(start + maxChars, block.length());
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

    private int findSplitPoint(String text, int start, int end, boolean lineOriented) {
        if (lineOriented) {
            int newline = text.lastIndexOf('\n', end);
            if (newline > start) {
                return newline;
            }
        }
        int sentenceSplit = findLatestSentenceBoundary(text, start, end);
        if (sentenceSplit > start) {
            return sentenceSplit;
        }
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

    private int findLatestSentenceBoundary(String text, int start, int end) {
        int searchFrom = Math.min(end - 1, text.length() - 2);
        for (int i = searchFrom; i > start; i--) {
            char ch = text.charAt(i);
            if ((ch == '.' || ch == '?' || ch == '!') && Character.isWhitespace(text.charAt(i + 1))) {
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
