package io.github.apollo55.ruleslawyer.rulebook.service;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shared Markdown sanitization and page-marker utilities used by PDF extractor implementations.
 */
final class MarkdownExtractorSupport {

    /**
     * Markdown page separator template; {@code %page-number%} is replaced with the 1-based page number.
     */
    static final String PAGE_MARKER_TEMPLATE = "\n\n<!-- page: %page-number% -->\n\n";

    private static final Pattern ATX_HEADING = Pattern.compile("^(#{1,6})\\s+(.*)$");
    private static final Pattern LOCAL_IMAGE_LINK = Pattern.compile(
            "!\\[[^\\]]*]\\((?!https?://)[^)\\s]+\\.(?:png|jpe?g|webp|gif|bmp|tiff?)\\)",
            Pattern.CASE_INSENSITIVE
    );

    private MarkdownExtractorSupport() {}

    /**
     * Represents sanitized or raw Markdown extracted for a single 1-based page.
     *
     * @param pageNumber 1-based page number in the source PDF
     * @param markdown   page Markdown content
     */
    record PageMarkdown(int pageNumber, String markdown) {}

    /**
     * Builds the canonical Markdown page marker comment for a 1-based page number.
     *
     * @param pageNumber 1-based page number
     * @return formatted {@code <!-- page: N -->} marker surrounded by blank lines
     */
    static String pageMarker(int pageNumber) {
        return PAGE_MARKER_TEMPLATE.replace("%page-number%", String.valueOf(pageNumber));
    }

    /**
     * Cleans Markdown artifacts outside fenced code blocks: replaces literal {@code \t} escape
     * sequences and real tab characters with spaces, strips trailing horizontal whitespace, and
     * collapses repeated spaces in ATX headings.
     *
     * <p>When {@code stripLocalImageLinks} is {@code true}, also removes non-HTTP local image
     * placeholder links (for example {@code ![img-0.jpeg](img-0.jpeg)}) and collapses runs of
     * more than two consecutive blank lines outside fenced code blocks.
     *
     * @param mdContent            raw Markdown content
     * @param stripLocalImageLinks whether to strip local image links and collapse extra blank lines
     * @return sanitized Markdown string (never {@code null})
     */
    static String sanitizeMarkdown(String mdContent, boolean stripLocalImageLinks) {
        if (mdContent == null || mdContent.isEmpty()) {
            return mdContent == null ? "" : mdContent;
        }
        String[] lines = mdContent.split("\\R", -1);
        StringBuilder result = new StringBuilder(mdContent.length());
        String activeFence = null;
        boolean emittedAnyLine = false;
        int consecutiveBlankLines = 0;

        for (String line : lines) {
            String trimmed = line.strip();

            if (activeFence != null) {
                if (trimmed.startsWith(activeFence) && trimmed.substring(activeFence.length()).isBlank()) {
                    activeFence = null;
                }
                if (emittedAnyLine) {
                    result.append('\n');
                }
                result.append(line);
                emittedAnyLine = true;
                consecutiveBlankLines = 0;
                continue;
            }

            if (trimmed.startsWith("```")) {
                activeFence = "```";
                if (emittedAnyLine) {
                    result.append('\n');
                }
                result.append(line);
                emittedAnyLine = true;
                consecutiveBlankLines = 0;
                continue;
            }
            if (trimmed.startsWith("~~~")) {
                activeFence = "~~~";
                if (emittedAnyLine) {
                    result.append('\n');
                }
                result.append(line);
                emittedAnyLine = true;
                consecutiveBlankLines = 0;
                continue;
            }

            String cleaned = line.replace("\\t", " ")
                    .replace('\t', ' ');
            if (stripLocalImageLinks) {
                cleaned = LOCAL_IMAGE_LINK.matcher(cleaned).replaceAll("");
            }
            cleaned = cleaned.replaceAll("[ \\t]+$", "");

            if (stripLocalImageLinks && cleaned.isEmpty()) {
                consecutiveBlankLines++;
                if (consecutiveBlankLines > 1) {
                    continue;
                }
            } else {
                consecutiveBlankLines = 0;
                String cleanedTrimmed = cleaned.stripLeading();
                Matcher headingMatcher = ATX_HEADING.matcher(cleanedTrimmed);
                if (headingMatcher.matches()) {
                    String collapsedTitle = headingMatcher.group(2).strip().replaceAll(" {2,}", " ");
                    cleaned = headingMatcher.group(1) + (collapsedTitle.isEmpty() ? "" : " " + collapsedTitle);
                }
            }

            if (emittedAnyLine) {
                result.append('\n');
            }
            result.append(cleaned);
            emittedAnyLine = true;
        }
        return result.toString();
    }

    /**
     * Assembles per-page Markdown entries into a single document annotated with sequential
     * {@code <!-- page: N -->} markers.
     *
     * @param pages                ordered list of page Markdown entries
     * @param stripLocalImageLinks whether to strip local image links during sanitization
     * @return combined Markdown document with page markers
     */
    static String assemblePagedMarkdown(List<PageMarkdown> pages, boolean stripLocalImageLinks) {
        if (pages == null || pages.isEmpty()) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        for (PageMarkdown page : pages) {
            result.append(pageMarker(page.pageNumber()));
            String sanitized = sanitizeMarkdown(page.markdown(), stripLocalImageLinks);
            String trimmed = trimBlankBoundaryLines(sanitized);
            result.append(trimmed);
        }
        return result.toString();
    }

    /**
     * Trims leading and trailing whitespace and strips trailing {@code /} characters from a base URL.
     *
     * @param baseUrl raw base URL
     * @return normalized base URL without trailing slashes
     */
    static String normalizeBaseUrl(String baseUrl) {
        String trimmed = baseUrl == null ? "" : baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String trimBlankBoundaryLines(String text) {
        if (text.isEmpty()) {
            return "";
        }
        int start = 0;
        int end = text.length();
        while (start < end && (text.charAt(start) == '\n' || text.charAt(start) == '\r')) {
            start++;
        }
        while (end > start && (text.charAt(end - 1) == '\n' || text.charAt(end - 1) == '\r')) {
            end--;
        }
        return text.substring(start, end);
    }
}
