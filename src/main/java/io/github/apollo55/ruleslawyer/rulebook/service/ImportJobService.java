package io.github.apollo55.ruleslawyer.rulebook.service;

import io.github.apollo55.ruleslawyer.rulebook.dto.ImportJobResponse;
import io.github.apollo55.ruleslawyer.rulebook.dto.ImportJobStatus;
import io.github.apollo55.ruleslawyer.rulebook.dto.RulebookSummary;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Manages in-memory asynchronous PDF and Markdown rulebook import jobs.
 *
 * <p>Inputs are validated synchronously before enqueuing so callers receive immediate HTTP 400
 * feedback on invalid requests. Finished job records are bounded to the 100 most recent entries,
 * while active jobs ({@code QUEUED}, {@code EXTRACTING}, {@code PARSING}, {@code EMBEDDING})
 * are never evicted.
 */
@Service
public class ImportJobService {

    private static final Logger log = LoggerFactory.getLogger(ImportJobService.class);
    private static final int MAX_FINISHED_JOBS = 100;
    private static final int MAX_ERROR_MESSAGE_LENGTH = 500;

    private final RulebookService rulebookService;
    private final SearchProperties searchProperties;
    private final ExecutorService executorService;
    private final ConcurrentHashMap<UUID, JobRecord> jobs = new ConcurrentHashMap<>();
    private final Object evictionLock = new Object();

    /**
     * Constructs an {@code ImportJobService} with a bounded daemon worker pool.
     *
     * @param rulebookService  Spring-proxied rulebook service executing imports inside transactions
     * @param searchProperties search configuration supplying the default FTS language
     * @param maxConcurrency   maximum concurrent import jobs (clamped to at least {@code 1})
     */
    public ImportJobService(
            RulebookService rulebookService,
            SearchProperties searchProperties,
            @Value("${ruleslawyer.import-jobs.max-concurrency:1}") int maxConcurrency
    ) {
        this.rulebookService = rulebookService;
        this.searchProperties = searchProperties;
        int workers = Math.max(1, maxConcurrency);
        AtomicInteger threadIndex = new AtomicInteger(1);
        this.executorService = Executors.newFixedThreadPool(workers, runnable -> {
            Thread thread = new Thread(runnable, "ruleslawyer-import-" + threadIndex.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Validates and enqueues an asynchronous PDF rulebook import job.
     *
     * @param title      display title of the rulebook; must not be blank
     * @param gameSystem tabletop game system name; must not be blank
     * @param pdfBytes   raw PDF document bytes; must not be {@code null} or empty
     * @param language   optional PostgreSQL FTS language, ISO code, or BCP-47 tag
     * @return initial {@link ImportJobStatus#QUEUED} job snapshot
     * @throws IllegalArgumentException if any required argument is blank/empty or {@code language} is unsupported
     * @throws InvalidPdfException      if {@code pdfBytes} is not a valid parseable PDF or has no pages
     */
    public ImportJobResponse submitPdfImport(String title, String gameSystem, byte[] pdfBytes, String language) {
        return submitPdfImport(title, gameSystem, pdfBytes, language, RulebookExtractor.ExtractionOptions.defaults());
    }

    /**
     * Validates and enqueues an asynchronous PDF rulebook import job with optional per-request
     * PDF extraction overrides.
     *
     * @param title      display title of the rulebook; must not be blank
     * @param gameSystem tabletop game system name; must not be blank
     * @param pdfBytes   raw PDF document bytes; must not be {@code null} or empty
     * @param language   optional PostgreSQL FTS language, ISO code, or BCP-47 tag
     * @param options    optional per-request PDF extraction overrides; {@code null} uses configured defaults
     * @return initial {@link ImportJobStatus#QUEUED} job snapshot
     * @throws IllegalArgumentException if any required argument is blank/empty, {@code language} is unsupported,
     *                                  or {@code options} contains an invalid {@code extractor} or {@code readingOrder}
     * @throws InvalidPdfException      if {@code pdfBytes} is not a valid parseable PDF or has no pages
     */
    public ImportJobResponse submitPdfImport(
            String title,
            String gameSystem,
            byte[] pdfBytes,
            String language,
            RulebookExtractor.ExtractionOptions options
    ) {
        String normalizedTitle = requireNonBlank(title, "title");
        String normalizedSystem = requireNonBlank(gameSystem, "gameSystem");
        if (pdfBytes == null || pdfBytes.length == 0) {
            throw new IllegalArgumentException("pdfBytes must not be empty");
        }
        OpenDataLoaderPdfExtractor.validatePdfAndCountPages(pdfBytes);
        FtsLanguage resolvedLanguage = FtsLanguage.resolveOrDefault(
                language, searchProperties.resolveDefaultFtsLanguage()
        );
        RulebookExtractor.ExtractionOptions effectiveOptions =
                options != null ? options : RulebookExtractor.ExtractionOptions.defaults();
        String validatedExtractor = (effectiveOptions.extractor() != null && !effectiveOptions.extractor().isBlank())
                ? PdfExtractorProperties.validateExtractor(effectiveOptions.extractor())
                : null;
        String validatedReadingOrder = (effectiveOptions.readingOrder() != null && !effectiveOptions.readingOrder().isBlank())
                ? PdfExtractorProperties.validateReadingOrder(effectiveOptions.readingOrder())
                : null;
        RulebookExtractor.ExtractionOptions validatedOptions = new RulebookExtractor.ExtractionOptions(
                validatedExtractor,
                validatedReadingOrder,
                effectiveOptions.useStructTree()
        );
        byte[] payloadCopy = pdfBytes.clone();

        return enqueueJob(normalizedTitle, normalizedSystem, resolvedLanguage.postgresConfig(),
                job -> rulebookService.importRulebook(
                        normalizedTitle,
                        normalizedSystem,
                        payloadCopy,
                        resolvedLanguage.postgresConfig(),
                        validatedOptions,
                        job::updateStatus
                ));
    }

    /**
     * Validates and enqueues an asynchronous Markdown rulebook import job.
     *
     * @param title      display title of the rulebook; must not be blank
     * @param gameSystem tabletop game system name; must not be blank
     * @param markdown   Markdown text to parse and store; must not be blank or contain NUL bytes
     * @param language   optional PostgreSQL FTS language, ISO code, or BCP-47 tag
     * @return initial {@link ImportJobStatus#QUEUED} job snapshot
     * @throws IllegalArgumentException if any required argument is blank, {@code markdown} contains NUL bytes,
     *                                  or {@code language} is unsupported
     */
    public ImportJobResponse submitMarkdownImport(String title, String gameSystem, String markdown, String language) {
        String normalizedTitle = requireNonBlank(title, "title");
        String normalizedSystem = requireNonBlank(gameSystem, "gameSystem");
        if (markdown == null || markdown.isBlank()) {
            throw new IllegalArgumentException("markdown must not be blank");
        }
        if (markdown.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("markdown must not contain binary data");
        }
        FtsLanguage resolvedLanguage = FtsLanguage.resolveOrDefault(
                language, searchProperties.resolveDefaultFtsLanguage()
        );

        return enqueueJob(normalizedTitle, normalizedSystem, resolvedLanguage.postgresConfig(),
                job -> rulebookService.importMarkdownRulebook(
                        normalizedTitle,
                        normalizedSystem,
                        markdown,
                        resolvedLanguage.postgresConfig(),
                        job::updateStatus
                ));
    }

    /**
     * Returns the current snapshot of an import job.
     *
     * @param jobId unique identifier of the import job
     * @return job status and result metadata
     * @throws ImportJobNotFoundException if no job exists with {@code jobId}
     */
    public ImportJobResponse getJob(UUID jobId) {
        JobRecord record = jobs.get(jobId);
        if (record == null) {
            throw new ImportJobNotFoundException(jobId);
        }
        return record.toResponse();
    }

    /**
     * Lists all tracked import jobs ordered from newest ({@code createdAt} descending) to oldest.
     *
     * @return immutable list of job snapshots
     */
    public List<ImportJobResponse> listJobs() {
        return jobs.values().stream()
                .map(JobRecord::toResponse)
                .sorted(Comparator.comparing(ImportJobResponse::createdAt).reversed())
                .toList();
    }

    /**
     * Shuts down the background worker pool cleanly when the Spring context closes.
     */
    @PreDestroy
    public void shutdown() {
        executorService.shutdownNow();
        try {
            if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                log.warn("Import job executor did not terminate within 5 seconds");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private ImportJobResponse enqueueJob(
            String title,
            String gameSystem,
            String language,
            JobTask task
    ) {
        UUID jobId = UUID.randomUUID();
        JobRecord record = new JobRecord(jobId, title, gameSystem, language, Instant.now());
        ImportJobResponse initialResponse = record.toResponse();
        jobs.put(jobId, record);

        try {
            executorService.submit(() -> runJob(record, task));
        } catch (RejectedExecutionException ex) {
            record.markFailed("Import service is shutting down");
            evictFinishedJobsIfNeeded();
            throw ex;
        }
        return initialResponse;
    }

    private void runJob(JobRecord record, JobTask task) {
        record.markStarted();
        try {
            RulebookSummary summary = task.execute(record);
            record.markCompleted(summary);
        } catch (RuntimeException ex) {
            log.warn("Async rulebook import job {} failed: {}", record.jobId, ex.getMessage(), ex);
            record.markFailed(toSafeErrorMessage(ex));
        } catch (Throwable ex) {
            log.error("Async rulebook import job {} aborted unexpectedly", record.jobId, ex);
            record.markFailed("Unexpected error during rulebook import");
        } finally {
            evictFinishedJobsIfNeeded();
        }
    }

    private void evictFinishedJobsIfNeeded() {
        synchronized (evictionLock) {
            List<JobRecord> finished = jobs.values().stream()
                    .filter(JobRecord::isTerminal)
                    .sorted(Comparator
                            .comparing(JobRecord::completedAt, Comparator.nullsFirst(Comparator.naturalOrder()))
                            .thenComparing(JobRecord::createdAt))
                    .toList();
            int excess = finished.size() - MAX_FINISHED_JOBS;
            for (int i = 0; i < excess; i++) {
                jobs.remove(finished.get(i).jobId);
            }
        }
    }

    private String toSafeErrorMessage(Throwable ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return ex.getClass().getSimpleName() + ": Import failed";
        }
        String sanitized = message.replaceAll("\\s+", " ").strip();
        if (sanitized.length() > MAX_ERROR_MESSAGE_LENGTH) {
            return sanitized.substring(0, MAX_ERROR_MESSAGE_LENGTH - 3) + "...";
        }
        return sanitized;
    }

    private String requireNonBlank(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.strip();
    }

    @FunctionalInterface
    private interface JobTask {
        RulebookSummary execute(JobRecord job);
    }

    private static final class JobRecord {

        private final UUID jobId;
        private final String title;
        private final String gameSystem;
        private final String language;
        private final Instant createdAt;

        private ImportJobStatus status = ImportJobStatus.QUEUED;
        private Long rulebookId;
        private RulebookSummary rulebook;
        private String errorMessage;
        private Instant startedAt;
        private Instant completedAt;

        private JobRecord(UUID jobId, String title, String gameSystem, String language, Instant createdAt) {
            this.jobId = jobId;
            this.title = title;
            this.gameSystem = gameSystem;
            this.language = language;
            this.createdAt = createdAt;
        }

        private synchronized void markStarted() {
            if (startedAt == null) {
                startedAt = Instant.now();
            }
        }

        private synchronized void updateStatus(ImportJobStatus newStatus) {
            if (newStatus == null || status.isTerminal()) {
                return;
            }
            if (startedAt == null) {
                startedAt = Instant.now();
            }
            status = newStatus;
        }

        private synchronized void markCompleted(RulebookSummary summary) {
            Instant now = Instant.now();
            if (startedAt == null) {
                startedAt = now;
            }
            status = ImportJobStatus.COMPLETED;
            rulebook = summary;
            rulebookId = summary != null ? summary.id() : null;
            errorMessage = null;
            completedAt = now;
        }

        private synchronized void markFailed(String message) {
            Instant now = Instant.now();
            if (startedAt == null) {
                startedAt = now;
            }
            status = ImportJobStatus.FAILED;
            errorMessage = message;
            completedAt = now;
        }

        private synchronized boolean isTerminal() {
            return status.isTerminal();
        }

        private synchronized Instant completedAt() {
            return completedAt;
        }

        private Instant createdAt() {
            return createdAt;
        }

        private synchronized ImportJobResponse toResponse() {
            return new ImportJobResponse(
                    jobId,
                    status,
                    title,
                    gameSystem,
                    language,
                    rulebookId,
                    rulebook,
                    errorMessage,
                    createdAt,
                    startedAt,
                    completedAt
            );
        }
    }
}
