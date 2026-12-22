package io.github.apollo55.ruleslawyer.rulebook.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Status and result payload for an asynchronous rulebook import job.
 *
 * @param jobId        unique identifier of the import job
 * @param status       current lifecycle state of the job
 * @param title        normalized display title of the rulebook
 * @param gameSystem   normalized tabletop game system name
 * @param language     resolved PostgreSQL full-text search language configuration
 * @param rulebookId   ID of the created rulebook once {@link ImportJobStatus#COMPLETED}, otherwise {@code null}
 * @param rulebook     summary of the created rulebook once {@link ImportJobStatus#COMPLETED}, otherwise {@code null}
 * @param errorMessage safe failure message when {@link ImportJobStatus#FAILED}, otherwise {@code null}
 * @param createdAt    timestamp when the job was accepted and queued
 * @param startedAt    timestamp when background execution started, or {@code null} if still queued
 * @param completedAt  timestamp when the job reached a terminal state, or {@code null} if still running
 */
public record ImportJobResponse(
        UUID jobId,
        ImportJobStatus status,
        String title,
        String gameSystem,
        String language,
        Long rulebookId,
        RulebookSummary rulebook,
        String errorMessage,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt
) {}
