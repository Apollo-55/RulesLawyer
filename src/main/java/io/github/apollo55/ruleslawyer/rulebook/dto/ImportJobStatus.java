package io.github.apollo55.ruleslawyer.rulebook.dto;

/**
 * Lifecycle states of an asynchronous rulebook import job.
 */
public enum ImportJobStatus {
    QUEUED,
    EXTRACTING,
    PARSING,
    EMBEDDING,
    COMPLETED,
    FAILED;

    /**
     * Returns {@code true} if the job has reached a terminal state ({@link #COMPLETED} or {@link #FAILED}).
     *
     * @return {@code true} when no further status transitions will occur
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED;
    }
}
