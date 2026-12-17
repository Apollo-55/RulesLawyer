package io.github.apollo55.ruleslawyer.rulebook.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Stores, reads, and deletes raw rulebook Markdown files on the local filesystem.
 *
 * <p>Files are named {@code <rulebookId>-<slug>.md} inside the configured directory, and all
 * path lookups are guarded against directory traversal.
 */
@Service
public class MarkdownStorageService {

    private static final int MAX_SLUG_LENGTH = 80;
    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-z0-9]+");

    private final Path markdownDir;

    /**
     * Creates a storage service rooted at the specified directory.
     *
     * @param markdownDir base directory for Markdown files, normalized to an absolute path
     */
    public MarkdownStorageService(
            @Value("${ruleslawyer.storage.markdown-dir:./data/markdown}") Path markdownDir
    ) {
        // Normalize up front so startsWith() path-traversal checks behave consistently on relative configs.
        this.markdownDir = markdownDir.toAbsolutePath().normalize();
    }

    /**
     * Persists a rulebook's Markdown content to disk using a deterministic slugified filename.
     *
     * @param rulebookId persisted rulebook identifier; must not be {@code null}
     * @param title      rulebook title used to build the filename slug; falls back to {@code "rulebook"} if blank
     * @param markdown   Markdown content to write; {@code null} is written as an empty file
     * @return the generated filename relative to the storage directory
     * @throws IllegalArgumentException if {@code rulebookId} is {@code null} or the resulting path is unsafe
     * @throws UncheckedIOException     if creating the directory or writing the file fails
     */
    public String save(Long rulebookId, String title, String markdown) {
        if (rulebookId == null) {
            throw new IllegalArgumentException("rulebookId must not be null");
        }
        String fileName = rulebookId + "-" + toSlug(title) + ".md";
        Path target = resolveSafe(fileName);
        try {
            Files.createDirectories(markdownDir);
            Files.writeString(target, markdown == null ? "" : markdown, StandardCharsets.UTF_8);
            return fileName;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write markdown file: " + fileName, e);
        }
    }

    /**
     * Reads the full UTF-8 Markdown content for a previously stored file.
     *
     * @param fileName relative filename inside the storage directory
     * @return file contents as UTF-8 text
     * @throws IllegalArgumentException if {@code fileName} is blank or escapes the storage directory
     * @throws UncheckedIOException     if reading the file fails
     */
    public String read(String fileName) {
        Path target = resolveSafe(fileName);
        try {
            return Files.readString(target, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read markdown file: " + fileName, e);
        }
    }

    /**
     * Deletes a stored Markdown file if it exists, ignoring {@code null} or blank filenames.
     *
     * @param fileName relative filename to delete; no-op when {@code null} or blank
     * @throws IllegalArgumentException if a non-blank {@code fileName} escapes the storage directory
     * @throws UncheckedIOException     if deleting the file fails
     */
    public void deleteIfExists(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return;
        }
        Path target = resolveSafe(fileName);
        try {
            Files.deleteIfExists(target);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to delete markdown file: " + fileName, e);
        }
    }

    /**
     * Returns the normalized absolute directory where Markdown files are stored.
     *
     * @return absolute, normalized storage root path
     */
    Path getMarkdownDir() {
        return markdownDir;
    }

    private Path resolveSafe(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("fileName must not be blank");
        }
        Path target = markdownDir.resolve(fileName).normalize();
        // Reject traversal (e.g. "../foo") as well as paths like "." that resolve to the root directory itself.
        if (!target.startsWith(markdownDir) || target.equals(markdownDir)) {
            throw new IllegalArgumentException("Invalid markdown file name: " + fileName);
        }
        return target;
    }

    private String toSlug(String title) {
        if (title == null || title.isBlank()) {
            return "rulebook";
        }
        String lower = title.toLowerCase(Locale.ROOT);
        String slug = NON_ALPHANUMERIC.matcher(lower).replaceAll("-");
        slug = trimDashes(slug);
        if (slug.length() > MAX_SLUG_LENGTH) {
            // Re-trim after truncating so a cut on a word boundary does not leave a trailing dash.
            slug = trimDashes(slug.substring(0, MAX_SLUG_LENGTH));
        }
        return slug.isEmpty() ? "rulebook" : slug;
    }

    private String trimDashes(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && value.charAt(start) == '-') {
            start++;
        }
        while (end > start && value.charAt(end - 1) == '-') {
            end--;
        }
        return value.substring(start, end);
    }
}
