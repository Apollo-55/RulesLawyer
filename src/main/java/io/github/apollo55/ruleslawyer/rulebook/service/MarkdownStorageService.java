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

@Service
public class MarkdownStorageService {

    private static final int MAX_SLUG_LENGTH = 80;
    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^a-z0-9]+");

    private final Path markdownDir;

    public MarkdownStorageService(
            @Value("${ruleslawyer.storage.markdown-dir:./data/markdown}") Path markdownDir
    ) {
        this.markdownDir = markdownDir.toAbsolutePath().normalize();
    }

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

    public String read(String fileName) {
        Path target = resolveSafe(fileName);
        try {
            return Files.readString(target, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read markdown file: " + fileName, e);
        }
    }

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

    Path getMarkdownDir() {
        return markdownDir;
    }

    private Path resolveSafe(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            throw new IllegalArgumentException("fileName must not be blank");
        }
        Path target = markdownDir.resolve(fileName).normalize();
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
