package io.github.apollo55.ruleslawyer.rulebook.service;

import io.github.apollo55.ruleslawyer.rulebook.dto.ImportJobResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.ImportJobStatus;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ImportJobServiceTest {

    private RulebookService rulebookService;
    private SearchProperties searchProperties;
    private ImportJobService importJobService;

    @BeforeEach
    void setUp() {
        rulebookService = mock(RulebookService.class);
        searchProperties = mock(SearchProperties.class);
        when(searchProperties.resolveDefaultFtsLanguage()).thenReturn(FtsLanguage.ENGLISH);
        PdfExtractorProperties pdfProperties = new PdfExtractorProperties();
        OpenDataLoaderPdfExtractor odl = new OpenDataLoaderPdfExtractor(pdfProperties);
        DoclingRulebookExtractor docling = new DoclingRulebookExtractor(pdfProperties, odl);
        MistralOcrRulebookExtractor mistral = new MistralOcrRulebookExtractor(pdfProperties, odl);
        DelegatingRulebookExtractor delegating =
                new DelegatingRulebookExtractor(pdfProperties, List.of(odl, docling, mistral));
        importJobService = new ImportJobService(rulebookService, searchProperties, delegating, 2);
    }

    @AfterEach
    void tearDown() {
        if (importJobService != null) {
            importJobService.shutdown();
        }
    }

    @Test
    void pdfImportTransitionsThroughStagesAndCompletesWithRulebookSummary() throws Exception {
        byte[] pdfBytes = createMinimalPdf();
        RulebookSummary expected = new RulebookSummary(
                42L,
                "Core Rulebook",
                "D&D 5e",
                "german",
                120,
                "test:model",
                Instant.now()
        );
        CountDownLatch inExtracting = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);

        when(rulebookService.importRulebook(
                eq("Core Rulebook"),
                eq("D&D 5e"),
                any(byte[].class),
                eq("german"),
                eq(RulebookExtractor.ExtractionOptions.defaults()),
                any()
        )).thenAnswer(invocation -> {
            Consumer<ImportJobStatus> callback = invocation.getArgument(5);
            callback.accept(ImportJobStatus.EXTRACTING);
            inExtracting.countDown();
            assertThat(allowFinish.await(5, TimeUnit.SECONDS)).isTrue();
            callback.accept(ImportJobStatus.PARSING);
            callback.accept(ImportJobStatus.EMBEDDING);
            return expected;
        });

        ImportJobResponse initial = importJobService.submitPdfImport("  Core Rulebook  ", " D&D 5e ", pdfBytes, "de");
        // Mutate original array to confirm defensive copy.
        pdfBytes[0] = 'X';

        assertThat(initial.jobId()).isNotNull();
        assertThat(initial.status()).isEqualTo(ImportJobStatus.QUEUED);
        assertThat(initial.title()).isEqualTo("Core Rulebook");
        assertThat(initial.gameSystem()).isEqualTo("D&D 5e");
        assertThat(initial.language()).isEqualTo("german");
        assertThat(initial.createdAt()).isNotNull();
        assertThat(initial.rulebookId()).isNull();
        assertThat(initial.rulebook()).isNull();

        assertThat(inExtracting.await(5, TimeUnit.SECONDS)).isTrue();
        ImportJobResponse running = importJobService.getJob(initial.jobId());
        assertThat(running.status()).isEqualTo(ImportJobStatus.EXTRACTING);
        assertThat(running.startedAt()).isNotNull();
        assertThat(running.completedAt()).isNull();

        allowFinish.countDown();
        ImportJobResponse completed = awaitTerminal(initial.jobId());
        assertThat(completed.status()).isEqualTo(ImportJobStatus.COMPLETED);
        assertThat(completed.rulebookId()).isEqualTo(42L);
        assertThat(completed.rulebook()).isEqualTo(expected);
        assertThat(completed.errorMessage()).isNull();
        assertThat(completed.startedAt()).isNotNull();
        assertThat(completed.completedAt()).isNotNull();

        ArgumentCaptor<byte[]> bytesCaptor = ArgumentCaptor.forClass(byte[].class);
        verify(rulebookService).importRulebook(
                eq("Core Rulebook"),
                eq("D&D 5e"),
                bytesCaptor.capture(),
                eq("german"),
                eq(RulebookExtractor.ExtractionOptions.defaults()),
                any()
        );
        assertThat(bytesCaptor.getValue()[0]).isEqualTo((byte) '%');
    }

    @Test
    void pdfImportNormalizesAndForwardsExtractionOptions() {
        RulebookSummary expected = new RulebookSummary(
                9L, "Two Column Book", "OED", "english", 10, null, Instant.now()
        );
        when(rulebookService.importRulebook(
                eq("Two Column Book"),
                eq("OED"),
                any(byte[].class),
                eq("english"),
                eq(new RulebookExtractor.ExtractionOptions("opendataloader", "off", true)),
                any()
        )).thenReturn(expected);

        ImportJobResponse submitted = importJobService.submitPdfImport(
                "Two Column Book",
                "OED",
                createMinimalPdf(),
                null,
                new RulebookExtractor.ExtractionOptions(" OpenDataLoader ", " OFF ", true)
        );
        ImportJobResponse completed = awaitTerminal(submitted.jobId());
        assertThat(completed.status()).isEqualTo(ImportJobStatus.COMPLETED);
        assertThat(completed.rulebookId()).isEqualTo(9L);

        verify(rulebookService).importRulebook(
                eq("Two Column Book"),
                eq("OED"),
                any(byte[].class),
                eq("english"),
                eq(new RulebookExtractor.ExtractionOptions("opendataloader", "off", true)),
                any()
        );
    }

    @Test
    void markdownImportTransitionsAndCompletes() throws Exception {
        RulebookSummary expected = new RulebookSummary(
                7L,
                "Combat Errata",
                "Pathfinder",
                "english",
                0,
                null,
                Instant.now()
        );
        CountDownLatch inParsing = new CountDownLatch(1);
        CountDownLatch allowEmbedding = new CountDownLatch(1);

        when(rulebookService.importMarkdownRulebook(
                eq("Combat Errata"),
                eq("Pathfinder"),
                eq("# Combat\n\nRules."),
                eq("english"),
                any()
        )).thenAnswer(invocation -> {
            Consumer<ImportJobStatus> callback = invocation.getArgument(4);
            callback.accept(ImportJobStatus.PARSING);
            inParsing.countDown();
            assertThat(allowEmbedding.await(5, TimeUnit.SECONDS)).isTrue();
            callback.accept(ImportJobStatus.EMBEDDING);
            return expected;
        });

        ImportJobResponse submitted = importJobService.submitMarkdownImport(
                "Combat Errata",
                "Pathfinder",
                "# Combat\n\nRules.",
                null
        );

        assertThat(submitted.language()).isEqualTo("english");
        assertThat(inParsing.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(importJobService.getJob(submitted.jobId()).status()).isEqualTo(ImportJobStatus.PARSING);

        allowEmbedding.countDown();
        ImportJobResponse completed = awaitTerminal(submitted.jobId());
        assertThat(completed.status()).isEqualTo(ImportJobStatus.COMPLETED);
        assertThat(completed.rulebookId()).isEqualTo(7L);
        assertThat(completed.rulebook()).isEqualTo(expected);
        assertThat(completed.errorMessage()).isNull();
    }

    @Test
    void capturesFailedStatusAndSafeErrorMessageWhenImportThrows() {
        when(rulebookService.importRulebook(
                eq("Broken PDF"),
                eq("BFRPG"),
                any(byte[].class),
                eq("english"),
                eq(RulebookExtractor.ExtractionOptions.defaults()),
                any()
        )).thenThrow(new InvalidPdfException("Uploaded file is not a valid PDF"));

        ImportJobResponse submitted = importJobService.submitPdfImport(
                "Broken PDF",
                "BFRPG",
                createMinimalPdf(),
                "english"
        );

        ImportJobResponse failed = awaitTerminal(submitted.jobId());
        assertThat(failed.status()).isEqualTo(ImportJobStatus.FAILED);
        assertThat(failed.rulebookId()).isNull();
        assertThat(failed.rulebook()).isNull();
        assertThat(failed.errorMessage()).isEqualTo("Uploaded file is not a valid PDF");
        assertThat(failed.startedAt()).isNotNull();
        assertThat(failed.completedAt()).isNotNull();
    }

    @Test
    void capturesFallbackErrorMessageWhenExceptionMessageIsBlank() {
        when(rulebookService.importMarkdownRulebook(
                eq("Oops"),
                eq("BFRPG"),
                eq("# Heading"),
                eq("english"),
                any()
        )).thenThrow(new IllegalStateException("   "));

        ImportJobResponse submitted = importJobService.submitMarkdownImport("Oops", "BFRPG", "# Heading", null);
        ImportJobResponse failed = awaitTerminal(submitted.jobId());

        assertThat(failed.status()).isEqualTo(ImportJobStatus.FAILED);
        assertThat(failed.errorMessage()).isEqualTo("IllegalStateException: Import failed");
    }

    @Test
    void validatesInputsSynchronouslyBeforeEnqueuing() {
        byte[] validPdf = createMinimalPdf();
        assertThatThrownBy(() -> importJobService.submitPdfImport("   ", "D&D 5e", validPdf, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport("Title", "  ", validPdf, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport("Title", "D&D 5e", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport("Title", "D&D 5e", new byte[0], null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport("Title", "D&D 5e", "not a pdf".getBytes(StandardCharsets.UTF_8), null))
                .isInstanceOf(InvalidPdfException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport("Title", "D&D 5e", "%PDF-1.4\nbroken".getBytes(StandardCharsets.UTF_8), null))
                .isInstanceOf(InvalidPdfException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport("Title", "D&D 5e", validPdf, "klingon"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport(
                "Title",
                "D&D 5e",
                validPdf,
                null,
                new RulebookExtractor.ExtractionOptions("tesseract", null, null)
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport(
                "Title",
                "D&D 5e",
                validPdf,
                null,
                new RulebookExtractor.ExtractionOptions(null, "zigzag", null)
        )).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitPdfImport(
                "Title",
                "D&D 5e",
                validPdf,
                null,
                new RulebookExtractor.ExtractionOptions("mistral-ocr", null, null)
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MISTRAL_API_KEY");

        assertThatThrownBy(() -> importJobService.submitMarkdownImport("", "D&D 5e", "# Text", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitMarkdownImport("Title", "", "# Text", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitMarkdownImport("Title", "D&D 5e", null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitMarkdownImport("Title", "D&D 5e", "   \n", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitMarkdownImport("Title", "D&D 5e", "abc\0def", null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> importJobService.submitMarkdownImport("Title", "D&D 5e", "# Text", "klingon"))
                .isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(rulebookService);
        assertThat(importJobService.listJobs()).isEmpty();
    }

    @Test
    void listsJobsNewestFirstAndThrowsForUnknownJobId() throws Exception {
        when(rulebookService.importMarkdownRulebook(any(), any(), any(), any(), any()))
                .thenReturn(new RulebookSummary(1L, "Book", "D&D 5e", "english", 0, null, Instant.now()));

        ImportJobResponse first = importJobService.submitMarkdownImport("First", "D&D 5e", "# One", null);
        Thread.sleep(15);
        ImportJobResponse second = importJobService.submitMarkdownImport("Second", "D&D 5e", "# Two", null);

        List<ImportJobResponse> listed = importJobService.listJobs();
        assertThat(listed).extracting(ImportJobResponse::jobId).containsExactly(second.jobId(), first.jobId());

        UUID missing = UUID.randomUUID();
        assertThatThrownBy(() -> importJobService.getJob(missing))
                .isInstanceOf(ImportJobNotFoundException.class)
                .hasMessageContaining(missing.toString());
    }

    @Test
    void evictsOldestFinishedJobsBeyondHundredWithoutEvictingActiveJobs() throws Exception {
        CountDownLatch activeStarted = new CountDownLatch(1);
        CountDownLatch releaseActive = new CountDownLatch(1);

        when(rulebookService.importMarkdownRulebook(eq("Active Job"), any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    Consumer<ImportJobStatus> callback = invocation.getArgument(4);
                    callback.accept(ImportJobStatus.PARSING);
                    activeStarted.countDown();
                    assertThat(releaseActive.await(10, TimeUnit.SECONDS)).isTrue();
                    return new RulebookSummary(999L, "Active Job", "D&D 5e", "english", 0, null, Instant.now());
                });
        when(rulebookService.importMarkdownRulebook(any(), eq("Batch"), any(), any(), any()))
                .thenReturn(new RulebookSummary(1L, "Batch Book", "Batch", "english", 0, null, Instant.now()));

        ImportJobResponse activeJob = importJobService.submitMarkdownImport("Active Job", "D&D 5e", "# Active", null);
        assertThat(activeStarted.await(5, TimeUnit.SECONDS)).isTrue();

        for (int i = 0; i < 105; i++) {
            ImportJobResponse job = importJobService.submitMarkdownImport("Job " + i, "Batch", "# " + i, null);
            awaitTerminal(job.jobId());
        }

        // Active job must still be tracked and in PARSING state while finished jobs are capped at 100.
        assertThat(importJobService.getJob(activeJob.jobId()).status()).isEqualTo(ImportJobStatus.PARSING);
        assertThat(awaitFinishedCount(100)).isEqualTo(100);

        releaseActive.countDown();
        assertThat(awaitTerminal(activeJob.jobId()).status()).isEqualTo(ImportJobStatus.COMPLETED);
        assertThat(awaitFinishedCount(100)).isEqualTo(100);
    }

    private long awaitFinishedCount(long expected) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(5));
        long count = -1;
        while (Instant.now().isBefore(deadline)) {
            count = importJobService.listJobs().stream()
                    .filter(j -> j.status().isTerminal())
                    .count();
            if (count == expected) {
                return count;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for finished job eviction", e);
            }
        }
        return count;
    }

    private ImportJobResponse awaitTerminal(UUID jobId) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(5));
        while (Instant.now().isBefore(deadline)) {
            ImportJobResponse response = importJobService.getJob(jobId);
            if (response.status().isTerminal()) {
                return response;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while waiting for job " + jobId, e);
            }
        }
        throw new AssertionError("Timed out waiting for job " + jobId + ", last state: " + importJobService.getJob(jobId));
    }

    private byte[] createMinimalPdf() {
        try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new AssertionError("Failed to generate minimal test PDF", e);
        }
    }
}
