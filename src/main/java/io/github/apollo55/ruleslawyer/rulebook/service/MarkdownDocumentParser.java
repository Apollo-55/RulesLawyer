package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses Markdown documents into heading-delimited sections and size-bounded text chunks.
 *
 * <p>Recognizes ATX headings ({@code #} through {@code ######}) to build a hierarchical
 * section path (e.g. {@code "Chapter 1 > Combat"}), tracks page numbers from embedded
 * {@code <!-- page: N -->} markers, and ignores headings or page markers inside fenced
 * code blocks ({@code ```} or {@code ~~~}). Each section's content blocks are delegated
 * to {@link TextChunker} for chunking.
 */
@Service
public class MarkdownDocumentParser {

    /** Maximum character length of a parsed section's {@link ParsedSection#title()}. */
    static final int MAX_TITLE_LENGTH = 500;

    /** Maximum character length of a parsed section's {@link ParsedSection#sectionPath()}. */
    static final int MAX_SECTION_PATH_LENGTH = 1000;


    private static final Pattern PAGE_MARKER = Pattern.compile("^\\s*<!--\\s*page:\\s*(\\d+)\\s*-->\\s*$");
    private static final Pattern ATX_HEADING = Pattern.compile("^(#{1,6})\\s+(.+?)\\s*#*\\s*$");
    private static final Pattern KEY_VALUE_HEADING = Pattern.compile(
            "^[\\p{L}][\\p{L}-]{1,24}:\\s+(?:[+-]?\\d|[^\\n]{0,40}\\d\\s*/\\s*\\d).*$"
    );
    private static final String DEFAULT_PREAMBLE_TITLE = "Introduction";
    private static final String DEFAULT_FALLBACK_TITLE = "Document";

    /**
     * Top-level result of parsing a Markdown document.
     *
     * @param sections ordered list of parsed sections; empty if the input contains no content
     */
    public record ParsedDocument(List<ParsedSection> sections) {}

    /**
     * A single heading-delimited section (or preamble/fallback section) within a parsed document.
     *
     * @param sectionIndex 0-based position of this section in the document
     * @param level        ATX heading depth ({@code 1}–{@code 6}), or {@code 1} for preamble/fallback sections
     * @param title        section title, truncated to {@code MAX_TITLE_LENGTH} characters
     * @param sectionPath  hierarchical {@code " > "}-joined heading path, truncated to
     *                     {@code MAX_SECTION_PATH_LENGTH} characters
     * @param startPage    lowest observed page number for this section, or {@code null} if no page markers exist
     * @param endPage      highest observed page number for this section, or {@code null} if no page markers exist
     * @param chunks       ordered chunks produced for this section
     */
    public record ParsedSection(
            int sectionIndex,
            int level,
            String title,
            String sectionPath,
            Integer startPage,
            Integer endPage,
            List<ParsedChunk> chunks
    ) {}

    /**
     * A single text chunk belonging to a {@link ParsedSection}.
     *
     * @param chunkIndex 0-based document-wide index of this chunk across all sections
     * @param pageNumber page number where the chunk starts, or {@code null} if unknown
     * @param content    chunk text content
     */
    public record ParsedChunk(int chunkIndex, Integer pageNumber, String content) {}

    private final TextChunker textChunker;

    /**
     * Creates a parser that uses the given {@link TextChunker} to split section blocks into chunks.
     *
     * @param textChunker chunker used to split each section's paged blocks
     */
    public MarkdownDocumentParser(TextChunker textChunker) {
        this.textChunker = textChunker;
    }

    /**
     * Parses a Markdown document using the default maximum chunk size of 900 characters.
     *
     * @param markdown      raw Markdown text to parse; may be {@code null} or blank
     * @param fallbackTitle title used when the document contains no explicit headings;
     *                      defaults to {@code "Document"} if {@code null} or blank
     * @return parsed document containing its ordered sections, or an empty section list if input is blank
     * @see #parse(String, String, int)
     */
    public ParsedDocument parse(String markdown, String fallbackTitle) {
        return parse(markdown, fallbackTitle, TextChunker.DEFAULT_MAX_CHARS);
    }

    /**
     * Parses a Markdown document into sections split at headings and subheadings,
     * then chunks each section's content.
     *
     * <p>Content appearing before the first heading is placed in an {@code "Introduction"}
     * preamble section. If the document has no headings at all, a single section titled
     * with {@code fallbackTitle} (or {@code "Document"} if blank) is created.
     *
     * @param markdown      raw Markdown text to parse; returns an empty document if {@code null} or blank
     * @param fallbackTitle title used when the document has no explicit headings;
     *                      defaults to {@code "Document"} if {@code null} or blank
     * @param maxChunkChars maximum number of characters per generated chunk
     * @return a {@link ParsedDocument} containing the ordered list of parsed sections
     */
    public ParsedDocument parse(String markdown, String fallbackTitle, int maxChunkChars) {
        if (markdown == null || markdown.isBlank()) {
            return new ParsedDocument(List.of());
        }

        List<SectionDraft> drafts = splitIntoSections(markdown);
        if (drafts.isEmpty()) {
            return new ParsedDocument(List.of());
        }

        boolean hasExplicitHeadings = drafts.stream().anyMatch(SectionDraft::explicitHeading);
        int preambleLevel = drafts.stream()
                .filter(SectionDraft::explicitHeading)
                .mapToInt(SectionDraft::level)
                .findFirst()
                .orElse(1);
        String resolvedFallback = (fallbackTitle == null || fallbackTitle.isBlank())
                ? DEFAULT_FALLBACK_TITLE
                : fallbackTitle.strip();

        List<ParsedSection> sections = new ArrayList<>(drafts.size());
        int globalChunkIndex = 0;

        for (int i = 0; i < drafts.size(); i++) {
            SectionDraft draft = drafts.get(i);
            String title = draft.explicitHeading()
                    ? draft.title()
                    : (hasExplicitHeadings ? DEFAULT_PREAMBLE_TITLE : resolvedFallback);
            String path = draft.explicitHeading()
                    ? draft.sectionPath()
                    : title;
            int sectionLevel = (!draft.explicitHeading() && hasExplicitHeadings)
                    ? preambleLevel
                    : draft.level();

            String boundedTitle = truncate(title, MAX_TITLE_LENGTH);
            String boundedPath = truncate(path, MAX_SECTION_PATH_LENGTH);

            List<TextChunker.PagedBlock> blocks = new ArrayList<>();
            if (draft.headingLine() != null) {
                blocks.add(new TextChunker.PagedBlock(draft.startPage(), draft.headingLine()));
            }
            blocks.addAll(draft.blocks());

            List<TextChunker.PagedChunk> chunked = textChunker.chunkPagedBlocks(blocks, maxChunkChars);
            List<ParsedChunk> parsedChunks = new ArrayList<>(chunked.size());
            Integer minPage = draft.startPage();
            Integer maxPage = draft.endPage();

            for (TextChunker.PagedChunk chunk : chunked) {
                Integer chunkPage = chunk.pageNumber();
                if (chunkPage != null) {
                    minPage = minPage == null ? chunkPage : Math.min(minPage, chunkPage);
                    maxPage = maxPage == null ? chunkPage : Math.max(maxPage, chunkPage);
                }
                parsedChunks.add(new ParsedChunk(globalChunkIndex++, chunkPage, chunk.content()));
            }

            sections.add(new ParsedSection(
                    i,
                    sectionLevel,
                    boundedTitle,
                    boundedPath,
                    minPage,
                    maxPage,
                    parsedChunks
            ));
        }

        return new ParsedDocument(sections);
    }

    /**
     * Splits the raw Markdown line by line into {@link SectionDraft}s, tracking the active
     * heading hierarchy, current page marker, and fenced code blocks.
     */
    private List<SectionDraft> splitIntoSections(String markdown) {
        List<SectionDraft> drafts = new ArrayList<>();
        Deque<HeadingNode> headingStack = new ArrayDeque<>();

        SectionDraft currentSection = null;
        StringBuilder currentBlock = new StringBuilder();
        Integer currentPage = null;
        Integer currentBlockPage = null;
        String activeFence = null;

        String[] lines = markdown.split("\\R", -1);
        for (String rawLine : lines) {
            String trimmed = rawLine.strip();

            if (activeFence != null) {
                if (isClosingFence(trimmed, activeFence)) {
                    activeFence = null;
                }
                if (currentSection == null) {
                    currentSection = new SectionDraft(false, 1, null, null, null, currentPage);
                }
                if (currentBlock.isEmpty()) {
                    currentBlockPage = currentPage;
                } else {
                    currentBlock.append('\n');
                }
                currentBlock.append(rawLine);
                currentSection.observePage(currentPage);
                continue;
            }

            String fenceMarker = openingFenceMarker(trimmed);
            if (fenceMarker != null) {
                activeFence = fenceMarker;
                if (currentSection == null) {
                    currentSection = new SectionDraft(false, 1, null, null, null, currentPage);
                }
                if (currentBlock.isEmpty()) {
                    currentBlockPage = currentPage;
                } else {
                    currentBlock.append('\n');
                }
                currentBlock.append(rawLine);
                currentSection.observePage(currentPage);
                continue;
            }

            Matcher pageMatcher = PAGE_MARKER.matcher(trimmed);
            if (pageMatcher.matches()) {
                currentPage = Integer.parseInt(pageMatcher.group(1));
                if (currentSection != null && !currentBlock.isEmpty()) {
                    currentSection.observePage(currentPage);
                }
                continue;
            }

            Matcher headingMatcher = ATX_HEADING.matcher(trimmed);
            if (headingMatcher.matches()) {
                flushBlock(currentSection, currentBlock, currentBlockPage);
                currentBlockPage = null;

                int level = headingMatcher.group(1).length();
                String title = sanitizeHeadingTitle(headingMatcher.group(2));
                if (!title.isEmpty()) {
                    if (!isLikelyHeading(title)) {
                        if (currentSection == null) {
                            currentSection = new SectionDraft(false, 1, null, null, null, currentPage);
                        }
                        currentSection.addBlock(new TextChunker.PagedBlock(currentPage, "**" + title + "**"));
                        continue;
                    }
                    while (!headingStack.isEmpty() && headingStack.peek().level() >= level) {
                        headingStack.pop();
                    }
                    headingStack.push(new HeadingNode(level, title));
                    String path = buildPath(headingStack);
                    String headingLine = "#".repeat(level) + " " + title;

                    if (currentSection != null && currentSection.hasContent()) {
                        drafts.add(currentSection);
                    }
                    currentSection = new SectionDraft(true, level, title, path, headingLine, currentPage);
                    continue;
                }
            }

            if (trimmed.isEmpty()) {
                flushBlock(currentSection, currentBlock, currentBlockPage);
                currentBlockPage = null;
                continue;
            }

            if (currentSection == null) {
                currentSection = new SectionDraft(false, 1, null, null, null, currentPage);
            }
            if (currentBlock.isEmpty()) {
                currentBlockPage = currentPage;
            } else {
                currentBlock.append('\n');
            }
            currentBlock.append(rawLine.stripTrailing());
            currentSection.observePage(currentPage);
        }

        flushBlock(currentSection, currentBlock, currentBlockPage);
        if (currentSection != null && currentSection.hasContent()) {
            drafts.add(currentSection);
        }

        return drafts;
    }

    private void flushBlock(SectionDraft section, StringBuilder block, Integer blockPage) {
        if (block.isEmpty()) {
            return;
        }
        String content = block.toString().strip();
        block.setLength(0);
        if (section != null && !content.isEmpty()) {
            section.addBlock(new TextChunker.PagedBlock(blockPage, content));
        }
    }

    private String buildPath(Deque<HeadingNode> stack) {
        List<String> titles = new ArrayList<>(stack.size());
        Iterator<HeadingNode> desc = stack.descendingIterator();
        while (desc.hasNext()) {
            titles.add(desc.next().title());
        }
        return String.join(" > ", titles);
    }

    private String openingFenceMarker(String trimmedLine) {
        if (trimmedLine.startsWith("```")) {
            return "```";
        }
        if (trimmedLine.startsWith("~~~")) {
            return "~~~";
        }
        return null;
    }

    private boolean isClosingFence(String trimmedLine, String marker) {
        return trimmedLine.startsWith(marker) && trimmedLine.substring(marker.length()).isBlank();
    }

    private String sanitizeHeadingTitle(String rawTitle) {
        return rawTitle.replace("\\t", " ")
                .replace('\t', ' ')
                .replaceAll("\\s{2,}", " ")
                .strip();
    }

    /**
     * Heuristic filtering out inline labels and key-value metadata lines that PDF extractors
     * mistakenly emit as ATX headings while preserving editorial headings containing a colon.
     */
    static boolean isLikelyHeading(String title) {
        if (title == null || title.isBlank()) {
            return false;
        }
        String trimmed = title.strip();
        if (trimmed.endsWith(":")) {
            return false;
        }
        if (KEY_VALUE_HEADING.matcher(trimmed).matches()) {
            return false;
        }
        if (trimmed.length() > 140 && (trimmed.endsWith(".") || trimmed.endsWith("!") || trimmed.endsWith("?"))) {
            return false;
        }
        return true;
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String stripped = value.strip();
        return stripped.length() <= maxLength ? stripped : stripped.substring(0, maxLength);
    }

    private record HeadingNode(int level, String title) {}

    private static final class SectionDraft {
        private final boolean explicitHeading;
        private final int level;
        private final String title;
        private final String sectionPath;
        private final String headingLine;
        private final List<TextChunker.PagedBlock> blocks = new ArrayList<>();
        private Integer startPage;
        private Integer endPage;

        private SectionDraft(
                boolean explicitHeading,
                int level,
                String title,
                String sectionPath,
                String headingLine,
                Integer initialPage
        ) {
            this.explicitHeading = explicitHeading;
            this.level = level;
            this.title = title;
            this.sectionPath = sectionPath;
            this.headingLine = headingLine;
            this.startPage = initialPage;
            this.endPage = initialPage;
        }

        boolean explicitHeading() { return explicitHeading; }
        int level() { return level; }
        String title() { return title; }
        String sectionPath() { return sectionPath; }
        String headingLine() { return headingLine; }
        List<TextChunker.PagedBlock> blocks() { return blocks; }
        Integer startPage() { return startPage; }
        Integer endPage() { return endPage; }

        void observePage(Integer page) {
            if (page == null) {
                return;
            }
            startPage = startPage == null ? page : Math.min(startPage, page);
            endPage = endPage == null ? page : Math.max(endPage, page);
        }

        void addBlock(TextChunker.PagedBlock block) {
            blocks.add(block);
            observePage(block.pageNumber());
        }

        boolean hasContent() {
            return headingLine != null || !blocks.isEmpty();
        }
    }
}
