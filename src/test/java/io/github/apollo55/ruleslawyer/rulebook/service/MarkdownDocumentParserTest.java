package io.github.apollo55.ruleslawyer.rulebook.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MarkdownDocumentParserTest {

    private final MarkdownDocumentParser parser = new MarkdownDocumentParser(new TextChunker());

    @Test
    void parsesHeadingsHierarchyPageMarkersAndStripsMarkersFromChunks() {
        String markdown = """
                <!-- page: 1 -->

                This preamble explains how to use this book.

                # Combat

                Combat proceeds in turns.

                ## Falling [Hazard]

                <!-- page: 2 -->

                A creature takes 1d6 Bludgeoning damage per 10 feet.

                # Spells

                ## Fireball

                A bright streak flashes from your pointing finger.
                """;

        MarkdownDocumentParser.ParsedDocument doc = parser.parse(markdown, "Core Rules", 900);

        assertThat(doc.sections()).hasSize(5);

        MarkdownDocumentParser.ParsedSection preamble = doc.sections().get(0);
        assertThat(preamble.title()).isEqualTo("Introduction");
        assertThat(preamble.sectionPath()).isEqualTo("Introduction");
        assertThat(preamble.startPage()).isEqualTo(1);
        assertThat(preamble.chunks()).hasSize(1);
        assertThat(preamble.chunks().getFirst().content()).doesNotContain("<!-- page:");

        MarkdownDocumentParser.ParsedSection combat = doc.sections().get(1);
        assertThat(combat.level()).isEqualTo(1);
        assertThat(combat.title()).isEqualTo("Combat");
        assertThat(combat.sectionPath()).isEqualTo("Combat");
        assertThat(combat.startPage()).isEqualTo(1);

        MarkdownDocumentParser.ParsedSection falling = doc.sections().get(2);
        assertThat(falling.level()).isEqualTo(2);
        assertThat(falling.title()).isEqualTo("Falling [Hazard]");
        assertThat(falling.sectionPath()).isEqualTo("Combat > Falling [Hazard]");
        assertThat(falling.startPage()).isEqualTo(1);
        assertThat(falling.endPage()).isEqualTo(2);
        assertThat(falling.chunks().getFirst().content()).contains("## Falling [Hazard]");
        assertThat(falling.chunks().getFirst().content()).contains("1d6 Bludgeoning damage");
        assertThat(falling.chunks().getFirst().content()).doesNotContain("<!-- page:");

        MarkdownDocumentParser.ParsedSection fireball = doc.sections().get(4);
        assertThat(fireball.sectionPath()).isEqualTo("Spells > Fireball");
        assertThat(fireball.startPage()).isEqualTo(2);
    }

    @Test
    void fallsBackToRulebookTitleWhenMarkdownHasNoHeadings() {
        String markdown = "Plain paragraph one.\n\nPlain paragraph two.";

        MarkdownDocumentParser.ParsedDocument doc = parser.parse(markdown, "Sample RPG", 900);

        assertThat(doc.sections()).hasSize(1);
        MarkdownDocumentParser.ParsedSection only = doc.sections().getFirst();
        assertThat(only.title()).isEqualTo("Sample RPG");
        assertThat(only.sectionPath()).isEqualTo("Sample RPG");
        assertThat(only.startPage()).isNull();
        assertThat(only.chunks()).hasSize(1);
        assertThat(only.chunks().getFirst().pageNumber()).isNull();
    }

    @Test
    void ignoresHashesInsideFencedCodeBlocksAndPreservesMarkdownTables() {
        String markdown = """
                # Reference

                ```bash
                # This comment is not a heading
                echo "hello"
                ```

                | Level | Bonus |
                | --- | --- |
                | 1 | +2 |
                | 5 | +3 |
                """;

        MarkdownDocumentParser.ParsedDocument doc = parser.parse(markdown, "Ref", 900);

        assertThat(doc.sections()).hasSize(1);
        String content = doc.sections().getFirst().chunks().getFirst().content();
        assertThat(content).contains("# This comment is not a heading");
        assertThat(content).contains("| Level | Bonus |");
        assertThat(content).contains("| 5 | +3 |");
    }
}
