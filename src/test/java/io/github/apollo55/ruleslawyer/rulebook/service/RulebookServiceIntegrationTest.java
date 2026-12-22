package io.github.apollo55.ruleslawyer.rulebook.service;

import io.github.apollo55.ruleslawyer.AbstractPostgresIntegrationTest;
import io.github.apollo55.ruleslawyer.rulebook.dto.ReembedResult;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleChunkResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSearchResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RuleSectionResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookMarkdownResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookTocResponse;
import io.github.apollo55.ruleslawyer.rulebook.repository.RuleChunkSearchRepository;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class RulebookServiceIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired
    private RulebookService rulebookService;

    @Autowired
    private MarkdownStorageService markdownStorageService;

    @Autowired
    private RuleChunkSearchRepository ruleChunkSearchRepository;

    @Test
    void importsPdfWritesMarkdownSearchesReadsSectionAndChunkAndDeletesFile() throws IOException {
        byte[] pdfBytes = createSamplePdf(List.of(
                "Chapter 1: Movement and Exploration.",
                "Falling Damage: At the end of a fall, a creature takes 1d6 bludgeoning damage for every 10 feet it fell."
        ));

        RulebookSummary imported = rulebookService.importRulebook("Player's Handbook", "D&D 5e", pdfBytes);
        assertThat(imported.id()).isNotNull();
        assertThat(imported.pageCount()).isEqualTo(2);
        assertThat(imported.embeddingModel()).isNotBlank();

        RulebookMarkdownResponse markdown = rulebookService.getMarkdown(imported.id());
        Path storedPath = markdownStorageService.getMarkdownDir().resolve(markdown.fileName());
        assertThat(Files.exists(storedPath)).isTrue();
        assertThat(markdown.content()).contains("1d6 bludgeoning damage");

        RulebookTocResponse toc = rulebookService.getToc(imported.id());
        assertThat(toc.entries()).isNotEmpty();

        RuleSearchResponse search = rulebookService.searchRules(imported.id(), "falling damage", 0, 5);
        assertThat(search.hasMore()).isFalse();
        assertThat(search.hits()).isNotEmpty();
        var hit = search.hits().getFirst();
        assertThat(hit.chunkId()).isNotNull();
        assertThat(hit.sectionId()).isNotNull();
        assertThat(hit.pageNumber()).isEqualTo(2);
        assertThat(hit.content()).contains("1d6 bludgeoning damage");
        assertThat(hit.score()).isNotNull().isPositive();

        RuleSectionResponse section = rulebookService.getSection(imported.id(), hit.sectionId(), true);
        assertThat(section.content()).contains("1d6 bludgeoning damage");

        RuleChunkResponse chunk = rulebookService.getChunk(imported.id(), hit.chunkId(), 1);
        assertThat(chunk.chunkId()).isEqualTo(hit.chunkId());
        assertThat(chunk.content()).contains("1d6 bludgeoning damage");

        rulebookService.deleteRulebook(imported.id());
        assertThat(Files.exists(storedPath)).isFalse();
    }

    @Test
    void importsMarkdownDirectlyWithoutPdfExtraction() {
        String markdown = """
                # Combat

                Combat uses turns and initiative.

                ## Flanking

                Two allies on opposite sides gain advantage.
                """;

        RulebookSummary imported = rulebookService.importMarkdownRulebook("House Rules", "D&D 5e", markdown);
        assertThat(imported.id()).isNotNull();
        assertThat(imported.pageCount()).isEqualTo(0);

        RulebookMarkdownResponse stored = rulebookService.getMarkdown(imported.id());
        Path storedPath = markdownStorageService.getMarkdownDir().resolve(stored.fileName());
        assertThat(Files.exists(storedPath)).isTrue();
        assertThat(stored.content()).isEqualTo(markdown);

        RulebookTocResponse toc = rulebookService.getToc(imported.id());
        assertThat(toc.entries()).hasSize(2);
        assertThat(toc.entries().get(0).title()).isEqualTo("Combat");
        assertThat(toc.entries().get(1).sectionPath()).isEqualTo("Combat > Flanking");

        RuleSearchResponse search = rulebookService.searchRules(imported.id(), "opposite sides", 0, 5, SearchMode.KEYWORD);
        assertThat(search.hits()).hasSize(1);
        var hit = search.hits().getFirst();
        assertThat(hit.pageNumber()).isNull();
        assertThat(hit.sectionPath()).isEqualTo("Combat > Flanking");
        assertThat(hit.score()).isNotNull().isPositive();

        RuleSectionResponse section = rulebookService.getSection(imported.id(), hit.sectionId(), true);
        assertThat(section.content()).contains("Flanking").contains("advantage");

        RuleChunkResponse chunk = rulebookService.getChunk(imported.id(), hit.chunkId(), 1);
        assertThat(chunk.before()).hasSize(1);
        assertThat(chunk.before().getFirst().sectionTitle()).isEqualTo("Combat");

        rulebookService.deleteRulebook(imported.id());
        assertThat(Files.exists(storedPath)).isFalse();
    }

    @Test
    void importsMarkdownWithPageMarkersAndComputesPageCount() {
        String markdown = """
                <!-- page: 1 -->

                # Chapter One

                First page text.

                <!-- page: 2 -->

                ## Details

                Second page text.
                """;

        RulebookSummary imported = rulebookService.importMarkdownRulebook("Paged Notes", "BFRPG", markdown);
        assertThat(imported.pageCount()).isEqualTo(2);

        RulebookTocResponse toc = rulebookService.getToc(imported.id());
        assertThat(toc.entries().get(0).startPage()).isEqualTo(1);
        assertThat(toc.entries().get(1).startPage()).isEqualTo(2);
        assertThat(toc.entries().get(1).endPage()).isEqualTo(2);

        RuleSearchResponse search = rulebookService.searchRules(imported.id(), "Second page", 0, 5, SearchMode.KEYWORD);
        assertThat(search.hits()).hasSize(1);
        assertThat(search.hits().getFirst().pageNumber()).isEqualTo(2);
        rulebookService.deleteRulebook(imported.id());
    }

    @Test
    void supportsHybridKeywordSemanticAndCrossLanguageSearchModes() {
        String markdown = """
                # Combat

                ## Falling Hazard

                At the end of a fall, a creature takes 1d6 bludgeoning damage for every 10 feet it fell.

                ## Grapple

                Make an athletics check to grab and wrestle an opponent.

                ## Fireball

                A bright streak flashes to a point you choose and blossoms into an explosion of flame.
                """;

        RulebookSummary imported = rulebookService.importMarkdownRulebook("Rules Compendium", "D&D 5e", markdown);
        assertThat(imported.embeddingModel()).isEqualTo("test:deterministic-384");

        RuleSearchResponse keyword = rulebookService.searchRules(imported.id(), "1d6 bludgeoning", 0, 5, SearchMode.KEYWORD);
        assertThat(keyword.hits()).hasSize(1);
        assertThat(keyword.hits().getFirst().sectionTitle()).isEqualTo("Falling Hazard");
        assertThat(keyword.hits().getFirst().score()).isNotNull().isPositive();

        RuleSearchResponse hybrid = rulebookService.searchRules(imported.id(), "falling damage", 0, 5, SearchMode.HYBRID);
        assertThat(hybrid.hits()).isNotEmpty();
        assertThat(hybrid.hits().getFirst().sectionTitle()).isEqualTo("Falling Hazard");
        assertThat(hybrid.hits().getFirst().score()).isNotNull().isPositive();

        // Cross-language German -> English semantic query via TestEmbeddingConfig synonym buckets
        RuleSearchResponse germanFalling = rulebookService.searchRules(imported.id(), "Sturzschaden", 0, 5, SearchMode.SEMANTIC);
        assertThat(germanFalling.hits()).isNotEmpty();
        assertThat(germanFalling.hits().getFirst().sectionTitle()).isEqualTo("Falling Hazard");
        assertThat(germanFalling.hits().getFirst().score()).isNotNull().isPositive();

        RuleSearchResponse germanGrapple = rulebookService.searchRules(imported.id(), "Ringen", 0, 5, SearchMode.SEMANTIC);
        assertThat(germanGrapple.hits()).isNotEmpty();
        assertThat(germanGrapple.hits().getFirst().sectionTitle()).isEqualTo("Grapple");

        rulebookService.deleteRulebook(imported.id());
    }

    @Test
    void reembedsSingleRulebookAndAllRulebooks() {
        RulebookSummary first = rulebookService.importMarkdownRulebook("Book One", "D&D 5e", """
                # Falling

                A creature takes 1d6 bludgeoning damage per 10 feet fallen.
                """);
        RulebookSummary second = rulebookService.importMarkdownRulebook("Book Two", "D&D 5e", """
                # Spellcasting

                Counterspell interrupts a creature casting a spell.
                """);

        ruleChunkSearchRepository.clearEmbeddings(first.id());
        assertThat(rulebookService.searchRules(first.id(), "Sturzschaden", 0, 5, SearchMode.SEMANTIC).hits()).isEmpty();

        ReembedResult singleResult = rulebookService.reembedRulebook(first.id());
        assertThat(singleResult.rulebookId()).isEqualTo(first.id());
        assertThat(singleResult.embeddingModel()).isEqualTo("test:deterministic-384");
        assertThat(singleResult.chunksEmbedded()).isEqualTo(1);

        RuleSearchResponse afterReembed = rulebookService.searchRules(first.id(), "Sturzschaden", 0, 5, SearchMode.SEMANTIC);
        assertThat(afterReembed.hits()).hasSize(1);
        assertThat(afterReembed.hits().getFirst().sectionTitle()).isEqualTo("Falling");

        ruleChunkSearchRepository.clearEmbeddings(second.id());
        List<ReembedResult> allResults = rulebookService.reembedAllRulebooks();
        assertThat(allResults).hasSize(2);
        assertThat(allResults)
                .extracting(ReembedResult::rulebookId)
                .containsExactlyInAnyOrder(first.id(), second.id());
        assertThat(allResults).allSatisfy(result -> {
            assertThat(result.embeddingModel()).isEqualTo("test:deterministic-384");
            assertThat(result.chunksEmbedded()).isPositive();
        });

        RuleSearchResponse secondSemantic = rulebookService.searchRules(second.id(), "Gegenzauber", 0, 5, SearchMode.SEMANTIC);
        assertThat(secondSemantic.hits()).hasSize(1);
        assertThat(secondSemantic.hits().getFirst().sectionTitle()).isEqualTo("Spellcasting");

        rulebookService.deleteRulebook(first.id());
        rulebookService.deleteRulebook(second.id());
    }

    @Test
    void supportsPerRulebookFtsLanguagesCrossBookIsolationAndLanguageUpdate() {
        RulebookSummary germanBook = rulebookService.importMarkdownRulebook(
                "Wege der Alchimie",
                "DSA 4.1",
                """
                        # Rezepte

                        ## Heiltrank

                        Ein Heiltrank regeneriert sofort Lebenspunkte und heilt eine Wunde.

                        ## Zaubertrank

                        Dieses Elixier stellt Astralpunkte wieder her.
                        """,
                "de"
        );
        assertThat(germanBook.language()).isEqualTo("german");

        RuleSearchResponse dePlural = rulebookService.searchRules(germanBook.id(), "Heiltränke", 0, 5, SearchMode.KEYWORD);
        assertThat(dePlural.hits()).hasSize(1);
        assertThat(dePlural.hits().getFirst().sectionTitle()).isEqualTo("Heiltrank");

        RuleSearchResponse deWunden = rulebookService.searchRules(germanBook.id(), "Wunden", 0, 5, SearchMode.KEYWORD);
        assertThat(deWunden.hits()).hasSize(1);
        assertThat(deWunden.hits().getFirst().sectionTitle()).isEqualTo("Heiltrank");

        RuleSearchResponse deBoth = rulebookService.searchRules(germanBook.id(), "Heiltränke Wunden", 0, 5, SearchMode.KEYWORD);
        assertThat(deBoth.hits()).hasSize(1);
        assertThat(deBoth.hits().getFirst().sectionTitle()).isEqualTo("Heiltrank");

        RuleSearchResponse deHybrid = rulebookService.searchRules(germanBook.id(), "Heiltränke", 0, 5, SearchMode.HYBRID);
        assertThat(deHybrid.hits()).isNotEmpty();
        assertThat(deHybrid.hits().getFirst().sectionTitle()).isEqualTo("Heiltrank");

        RulebookSummary frenchBook = rulebookService.importMarkdownRulebook(
                "Manuel des Joueurs",
                "D&D 5e",
                """
                        # Objets Magiques

                        ## Potion de soin

                        Cette potion permet de soigner une blessure.
                        """,
                "fr"
        );
        assertThat(frenchBook.language()).isEqualTo("french");

        RuleSearchResponse frSoigne = rulebookService.searchRules(frenchBook.id(), "soigne", 0, 5, SearchMode.KEYWORD);
        assertThat(frSoigne.hits()).hasSize(1);
        assertThat(frSoigne.hits().getFirst().sectionTitle()).isEqualTo("Potion de soin");

        RuleSearchResponse frPotions = rulebookService.searchRules(frenchBook.id(), "potions", 0, 5, SearchMode.KEYWORD);
        assertThat(frPotions.hits()).hasSize(1);
        assertThat(frPotions.hits().getFirst().sectionTitle()).isEqualTo("Potion de soin");

        RulebookSummary englishBook = rulebookService.importMarkdownRulebook(
                "English Dice Rules",
                "D&D 5e",
                """
                        # Dice

                        ## Damage Die

                        Roll a die to determine damage.

                        ## Initiative

                        Roll a d20 for initiative.
                        """,
                "en"
        );
        assertThat(englishBook.language()).isEqualTo("english");

        // Cross-book search must isolate German stopword "die" from English chunks.
        RuleSearchResponse crossBookDie = rulebookService.searchRules(null, "roll a die", 0, 5, SearchMode.KEYWORD);
        assertThat(crossBookDie.hits())
                .extracting(hit -> hit.sectionTitle())
                .containsExactly("Damage Die");

        RuleSearchResponse crossBookGerman = rulebookService.searchRules(null, "Heiltränke", 0, 5, SearchMode.KEYWORD);
        assertThat(crossBookGerman.hits()).hasSize(1);
        assertThat(crossBookGerman.hits().getFirst().rulebookId()).isEqualTo(germanBook.id());

        // Changing a rulebook's FTS language re-indexes chunks immediately via trigger.
        RulebookSummary simpleBook = rulebookService.importMarkdownRulebook(
                "Alchimie Simple",
                "DSA 4.1",
                """
                        ## Heiltrank

                        Ein Heiltrank heilt sofort eine Wunde.
                        """,
                "simple"
        );
        assertThat(simpleBook.language()).isEqualTo("simple");
        assertThat(rulebookService.searchRules(simpleBook.id(), "Heiltränke", 0, 5, SearchMode.KEYWORD).hits()).isEmpty();

        RulebookSummary updated = rulebookService.updateRulebookLanguage(simpleBook.id(), "de");
        assertThat(updated.language()).isEqualTo("german");

        RuleSearchResponse afterUpdate = rulebookService.searchRules(simpleBook.id(), "Heiltränke", 0, 5, SearchMode.KEYWORD);
        assertThat(afterUpdate.hits()).hasSize(1);
        assertThat(afterUpdate.hits().getFirst().sectionTitle()).isEqualTo("Heiltrank");

        rulebookService.deleteRulebook(germanBook.id());
        rulebookService.deleteRulebook(frenchBook.id());
        rulebookService.deleteRulebook(englishBook.id());
        rulebookService.deleteRulebook(simpleBook.id());
    }

    @Test
    void filtersAndPaginatesTocLimitsSectionsAndIsolatesDoclingPreamble() {
        String longPara1 = "Alpha rule sentence. ".repeat(40).strip();
        String longPara2 = "Beta rule sentence. ".repeat(40).strip();
        String longPara3 = "Gamma rule sentence. ".repeat(40).strip();
        String markdown = """
                <!-- page: 1 -->

                Deckblatt und Vorwort vor der ersten Ueberschrift.

                ## Alchimie

                Einfuehrung in die Alchimie.

                ## Heiltrank

                %s

                %s

                %s

                ## Zaubertrank

                Stellt Astralpunkte wieder her.

                ## Artefakte

                ### Schutzamulett

                Schuetzt den Traeger.
                """.formatted(longPara1, longPara2, longPara3);

        RulebookSummary imported = rulebookService.importMarkdownRulebook("WDA Test", "DSA 4.1", markdown, "de");

        RulebookTocResponse fullToc = rulebookService.getToc(imported.id());
        assertThat(fullToc.totalEntries()).isEqualTo(6);
        assertThat(fullToc.truncated()).isFalse();
        assertThat(fullToc.entries().get(0).title()).isEqualTo("Introduction");
        assertThat(fullToc.entries().get(0).level()).isEqualTo(2);

        RulebookTocResponse queryToc = rulebookService.getToc(imported.id(), "heiltrank", null, null, null);
        assertThat(queryToc.totalEntries()).isEqualTo(1);
        assertThat(queryToc.truncated()).isFalse();
        assertThat(queryToc.entries().getFirst().title()).isEqualTo("Heiltrank");

        RulebookTocResponse depthToc = rulebookService.getToc(imported.id(), null, 2, null, null);
        assertThat(depthToc.totalEntries()).isEqualTo(5);
        assertThat(depthToc.entries())
                .extracting(entry -> entry.title())
                .doesNotContain("Schutzamulett");

        RulebookTocResponse page1Toc = rulebookService.getToc(imported.id(), null, null, 2, 0);
        assertThat(page1Toc.totalEntries()).isEqualTo(6);
        assertThat(page1Toc.truncated()).isTrue();
        assertThat(page1Toc.entries()).hasSize(2);

        RulebookTocResponse page2Toc = rulebookService.getToc(imported.id(), null, null, 2, 4);
        assertThat(page2Toc.totalEntries()).isEqualTo(6);
        assertThat(page2Toc.truncated()).isFalse();
        assertThat(page2Toc.entries()).hasSize(2);

        // Preamble level matches first ## heading, so includeSubsections=true stops before ## Alchimie.
        Long introId = fullToc.entries().get(0).sectionId();
        RuleSectionResponse intro = rulebookService.getSection(imported.id(), introId, true);
        assertThat(intro.content()).contains("Deckblatt und Vorwort");
        assertThat(intro.content()).doesNotContain("Alchimie").doesNotContain("Heiltrank");

        // Paginate Heiltrank with a small maxChars limit and reconstruct the full content.
        Long heiltrankId = queryToc.entries().getFirst().sectionId();
        RuleSectionResponse completeHeiltrank = rulebookService.getSection(imported.id(), heiltrankId, false, 50_000, 0);
        assertThat(completeHeiltrank.totalChunks()).isGreaterThan(1);
        assertThat(completeHeiltrank.truncated()).isFalse();

        StringBuilder reconstructed = new StringBuilder();
        Integer nextOffset = 0;
        int pages = 0;
        while (nextOffset != null) {
            RuleSectionResponse slice = rulebookService.getSection(imported.id(), heiltrankId, false, 1000, nextOffset);
            if (!reconstructed.isEmpty()) {
                reconstructed.append("\n\n");
            }
            reconstructed.append(slice.content());
            pages++;
            if (slice.truncated()) {
                assertThat(slice.nextOffsetChunks()).isNotNull().isGreaterThan(nextOffset);
                nextOffset = slice.nextOffsetChunks();
            } else {
                assertThat(slice.nextOffsetChunks()).isNull();
                nextOffset = null;
            }
        }
        assertThat(pages).isGreaterThan(1);
        assertThat(reconstructed.toString()).isEqualTo(completeHeiltrank.content());

        // Even when maxChars is smaller than a single chunk, at least one chunk is returned for forward progress.
        RuleSectionResponse tinyLimit = rulebookService.getSection(imported.id(), heiltrankId, false, 10, 0);
        assertThat(tinyLimit.returnedChunks()).isEqualTo(1);
        assertThat(tinyLimit.truncated()).isTrue();
        assertThat(tinyLimit.nextOffsetChunks()).isEqualTo(1);

        rulebookService.deleteRulebook(imported.id());
    }

    private byte[] createSamplePdf(List<String> pages) throws IOException {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            for (String text : pages) {
                PDPage page = new PDPage();
                doc.addPage(page);
                try (PDPageContentStream stream = new PDPageContentStream(doc, page)) {
                    stream.beginText();
                    stream.setFont(font, 12);
                    stream.newLineAtOffset(50, 700);
                    stream.showText(text);
                    stream.endText();
                }
            }
            doc.save(out);
            return out.toByteArray();
        }
    }
}
