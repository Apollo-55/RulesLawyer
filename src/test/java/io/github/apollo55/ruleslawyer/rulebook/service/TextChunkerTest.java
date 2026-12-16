package io.github.apollo55.ruleslawyer.rulebook.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TextChunkerTest {

    private final TextChunker chunker = new TextChunker();

    @Test
    void returnsEmptyListForBlankText() {
        assertThat(chunker.chunk("   \n\n  ")).isEmpty();
        assertThat(chunker.chunk(null)).isEmpty();
        assertThat(chunker.chunkMarkdown("   \n\n  ", "Combat")).isEmpty();
        assertThat(chunker.chunkMarkdown(null, "Combat")).isEmpty();
    }

    @Test
    void groupsShortParagraphsUpToMaxChars() {
        String text = "First rule.\n\nSecond rule.\n\nThird rule that is a bit longer.";

        List<String> chunks = chunker.chunk(text, 30);

        assertThat(chunks).containsExactly(
                "First rule.\n\nSecond rule.",
                "Third rule that is a bit",
                "longer."
        );
    }

    @Test
    void splitsSingleLongParagraphOnWhitespace() {
        String text = "Alpha Bravo Charlie Delta Echo Foxtrot";

        List<String> chunks = chunker.chunk(text, 15);

        assertThat(chunks).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(15));
        assertThat(String.join(" ", chunks)).isEqualTo(text);
    }

    @Test
    void chunkMarkdownSplitsOnHeadingsAndPropagatesSectionTitle() {
        String markdown = """
                Continuing previous section paragraph.

                ## Falling [Hazard]

                A creature takes 1d6 damage per 10 feet.

                ## Grappling

                Use an Unarmed Strike to grab a creature.""";

        List<TextChunker.TextChunk> chunks = chunker.chunkMarkdown(markdown, "Expertise", 200);

        assertThat(chunks).containsExactly(
                new TextChunker.TextChunk("Expertise", "Continuing previous section paragraph."),
                new TextChunker.TextChunk("Falling [Hazard]", "## Falling [Hazard]\n\nA creature takes 1d6 damage per 10 feet."),
                new TextChunker.TextChunk("Grappling", "## Grappling\n\nUse an Unarmed Strike to grab a creature.")
        );
    }

    @Test
    void chunkMarkdownSplitsOversizedParagraphAtSentenceBoundaries() {
        String markdown = """
                ### Wish

                Wish is the mightiest spell a mortal can cast. By speaking aloud, you alter reality itself. Another sentence follows here.""";

        List<TextChunker.TextChunk> chunks = chunker.chunkMarkdown(markdown, null, 70);

        assertThat(chunks).hasSize(3);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.sectionTitle()).isEqualTo("Wish");
            assertThat(chunk.content().length()).isLessThanOrEqualTo(70);
        });
        assertThat(chunks.get(1).content()).endsWith(".");
    }

    @Test
    void chunkPagedBlocksSplitsOversizedMarkdownTableAtRowBoundaries() {
        String table = """
                | Dice | Effect |
                | --- | --- |
                | 1 | First effect sentence. |
                | 2 | Second effect sentence. |
                | 3 | Third effect sentence. |""";

        List<TextChunker.PagedChunk> chunks = chunker.chunkPagedBlocks(
                List.of(new TextChunker.PagedBlock(12, table)),
                75
        );

        assertThat(chunks.size()).isGreaterThan(1);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.pageNumber()).isEqualTo(12);
            assertThat(chunk.content().length()).isLessThanOrEqualTo(75);
            for (String line : chunk.content().split("\\R")) {
                assertThat(line).startsWith("|").endsWith("|");
            }
        });
    }
}
