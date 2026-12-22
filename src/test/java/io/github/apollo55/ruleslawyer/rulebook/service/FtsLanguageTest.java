package io.github.apollo55.ruleslawyer.rulebook.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FtsLanguageTest {

    @ParameterizedTest
    @CsvSource({
            "english, english",
            "ENGLISH, english",
            "en, english",
            "en-US, english",
            "en_GB, english",
            "german, german",
            "  De  , german",
            "de-DE, german",
            "de_AT, german",
            "french, french",
            "fr, french",
            "fr-CA, french",
            "spanish, spanish",
            "es, spanish",
            "italian, italian",
            "it, italian",
            "dutch, dutch",
            "nl, dutch",
            "portuguese, portuguese",
            "pt-BR, portuguese",
            "norwegian, norwegian",
            "nb, norwegian",
            "nn, norwegian",
            "simple, simple",
            "none, simple",
            "und, simple"
    })
    void parsesPostgresNamesIsoCodesAndBcp47Tags(String input, String expectedConfig) {
        assertThat(FtsLanguage.parse(input).postgresConfig()).isEqualTo(expectedConfig);
    }

    @Test
    void resolveOrDefaultReturnsDefaultForNullOrBlankAndParsesOtherwise() {
        assertThat(FtsLanguage.resolveOrDefault(null, FtsLanguage.GERMAN)).isEqualTo(FtsLanguage.GERMAN);
        assertThat(FtsLanguage.resolveOrDefault("   ", FtsLanguage.FRENCH)).isEqualTo(FtsLanguage.FRENCH);
        assertThat(FtsLanguage.resolveOrDefault(null, null)).isEqualTo(FtsLanguage.ENGLISH);
        assertThat(FtsLanguage.resolveOrDefault("de-DE", FtsLanguage.ENGLISH)).isEqualTo(FtsLanguage.GERMAN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "klingon", "xx-YY", "english'; DROP TABLE rulebooks;--", "de; SELECT 1"})
    void rejectsBlankUnsupportedOrUnsafeLanguageInputs(String raw) {
        assertThatThrownBy(() -> FtsLanguage.parse(raw))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
