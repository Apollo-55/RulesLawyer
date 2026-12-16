package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class TextChunker {

    public static final int DEFAULT_MAX_CHARS = 900;

    public List<String> chunk(String text) {
        return chunk(text, DEFAULT_MAX_CHARS);
    }

    public List<String> chunk(String text, int maxChars) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        if (maxChars <= 0) {
            throw new IllegalArgumentException("maxChars must be positive");
        }

        String normalized = text.strip();
        if (normalized.length() <= maxChars) {
            return List.of(normalized);
        }

        String[] paragraphs = normalized.split("\\R{2,}");
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String rawParagraph : paragraphs) {
            String paragraph = rawParagraph.strip();
            if (paragraph.isEmpty()) {
                continue;
            }

            if (paragraph.length() > maxChars) {
                flush(current, chunks);
                splitLongParagraph(paragraph, maxChars, chunks);
                continue;
            }

            int separatorLen = current.isEmpty() ? 0 : 2;
            if (current.length() + separatorLen + paragraph.length() > maxChars) {
                flush(current, chunks);
            }
            if (!current.isEmpty()) {
                current.append("\n\n");
            }
            current.append(paragraph);
        }

        flush(current, chunks);
        return chunks;
    }

    private void splitLongParagraph(String paragraph, int maxChars, List<String> chunks) {
        int start = 0;
        while (start < paragraph.length()) {
            int end = Math.min(start + maxChars, paragraph.length());
            if (end < paragraph.length()) {
                int splitAt = findSplitPoint(paragraph, start, end);
                if (splitAt > start) {
                    end = splitAt;
                }
            }
            String piece = paragraph.substring(start, end).strip();
            if (!piece.isEmpty()) {
                chunks.add(piece);
            }
            start = end;
            while (start < paragraph.length() && Character.isWhitespace(paragraph.charAt(start))) {
                start++;
            }
        }
    }

    private int findSplitPoint(String text, int start, int end) {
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

    private void flush(StringBuilder current, List<String> chunks) {
        if (!current.isEmpty()) {
            chunks.add(current.toString());
            current.setLength(0);
        }
    }
}
