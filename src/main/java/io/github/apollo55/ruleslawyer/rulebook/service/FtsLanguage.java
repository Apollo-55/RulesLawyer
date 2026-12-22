package io.github.apollo55.ruleslawyer.rulebook.service;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Supported PostgreSQL 17 full-text search ({@code regconfig}) configurations for rulebook indexing.
 *
 * <p>Provides a closed allowlist of all 29 built-in PostgreSQL Snowball dictionaries plus
 * {@code simple}, accepting PostgreSQL configuration names, ISO 639-1 codes, and BCP-47 tags
 * (e.g. {@code "german"}, {@code "de"}, {@code "de-DE"}).
 */
public enum FtsLanguage {

    SIMPLE("simple", "none", "und"),
    ARABIC("arabic", "ar"),
    ARMENIAN("armenian", "hy"),
    BASQUE("basque", "eu"),
    CATALAN("catalan", "ca"),
    DANISH("danish", "da"),
    DUTCH("dutch", "nl"),
    ENGLISH("english", "en"),
    FINNISH("finnish", "fi"),
    FRENCH("french", "fr"),
    GERMAN("german", "de"),
    GREEK("greek", "el"),
    HINDI("hindi", "hi"),
    HUNGARIAN("hungarian", "hu"),
    INDONESIAN("indonesian", "id"),
    IRISH("irish", "ga"),
    ITALIAN("italian", "it"),
    LITHUANIAN("lithuanian", "lt"),
    NEPALI("nepali", "ne"),
    NORWEGIAN("norwegian", "no", "nb", "nn"),
    PORTUGUESE("portuguese", "pt"),
    ROMANIAN("romanian", "ro"),
    RUSSIAN("russian", "ru"),
    SERBIAN("serbian", "sr"),
    SPANISH("spanish", "es"),
    SWEDISH("swedish", "sv"),
    TAMIL("tamil", "ta"),
    TURKISH("turkish", "tr"),
    YIDDISH("yiddish", "yi");

    private static final Map<String, FtsLanguage> LOOKUP;

    static {
        Map<String, FtsLanguage> map = new HashMap<>();
        for (FtsLanguage lang : values()) {
            map.put(lang.postgresConfig, lang);
            for (String alias : lang.aliases) {
                map.put(alias.toLowerCase(Locale.ROOT), lang);
            }
        }
        LOOKUP = Collections.unmodifiableMap(map);
    }

    private final String postgresConfig;
    private final String[] aliases;

    FtsLanguage(String postgresConfig, String... aliases) {
        this.postgresConfig = postgresConfig;
        this.aliases = aliases;
    }

    /**
     * Returns the exact lowercase PostgreSQL {@code regconfig} dictionary name (e.g. {@code "german"}).
     *
     * @return PostgreSQL text search configuration name
     */
    public String postgresConfig() {
        return postgresConfig;
    }

    /**
     * Parses a PostgreSQL configuration name, ISO 639-1 code, or BCP-47 tag into an {@link FtsLanguage}.
     *
     * @param raw language string to parse; must not be {@code null} or blank
     * @return resolved {@link FtsLanguage}
     * @throws IllegalArgumentException if {@code raw} is blank or unsupported
     */
    public static FtsLanguage parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("FTS language must not be blank");
        }
        String normalized = raw.strip().toLowerCase(Locale.ROOT);
        FtsLanguage match = LOOKUP.get(normalized);
        if (match == null) {
            int dashIdx = normalized.indexOf('-');
            int underscoreIdx = normalized.indexOf('_');
            int sepIdx;
            if (dashIdx >= 0 && underscoreIdx >= 0) {
                sepIdx = Math.min(dashIdx, underscoreIdx);
            } else {
                sepIdx = Math.max(dashIdx, underscoreIdx);
            }
            if (sepIdx > 0) {
                match = LOOKUP.get(normalized.substring(0, sepIdx));
            }
        }
        if (match == null) {
            throw new IllegalArgumentException(
                    "Unsupported FTS language: '" + raw.strip()
                            + "'. Supported PostgreSQL configurations include: "
                            + "english (en), german (de), french (fr), spanish (es), italian (it), "
                            + "dutch (nl), portuguese (pt), simple, and all other built-in PostgreSQL Snowball dictionaries."
            );
        }
        return match;
    }

    /**
     * Resolves {@code raw} via {@link #parse(String)}, or returns {@code defaultLanguage}
     * (falling back to {@link #ENGLISH}) when {@code raw} is {@code null} or blank.
     *
     * @param raw             optional language string
     * @param defaultLanguage fallback language when {@code raw} is {@code null} or blank
     * @return resolved {@link FtsLanguage}
     * @throws IllegalArgumentException if {@code raw} is non-blank and unsupported
     */
    public static FtsLanguage resolveOrDefault(String raw, FtsLanguage defaultLanguage) {
        if (raw == null || raw.isBlank()) {
            return defaultLanguage != null ? defaultLanguage : ENGLISH;
        }
        return parse(raw);
    }
}
