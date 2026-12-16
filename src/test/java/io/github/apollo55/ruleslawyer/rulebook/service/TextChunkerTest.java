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
}
