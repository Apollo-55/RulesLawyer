package io.github.apollo55.ruleslawyer.rulebook.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarkdownStorageServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void savesReadsAndDeletesMarkdownFiles() {
        MarkdownStorageService storage = new MarkdownStorageService(tempDir);

        String fileName = storage.save(42L, "System Reference Document 5.2.1!", "# Combat\n\nRoll Initiative.");

        assertThat(fileName).isEqualTo("42-system-reference-document-5-2-1.md");
        assertThat(Files.exists(tempDir.resolve(fileName))).isTrue();
        assertThat(storage.read(fileName)).isEqualTo("# Combat\n\nRoll Initiative.");

        storage.deleteIfExists(fileName);
        assertThat(Files.exists(tempDir.resolve(fileName))).isFalse();
    }

    @Test
    void rejectsPathTraversalFileNames() {
        MarkdownStorageService storage = new MarkdownStorageService(tempDir);

        assertThatThrownBy(() -> storage.read("../secret.md"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> storage.deleteIfExists("../secret.md"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
