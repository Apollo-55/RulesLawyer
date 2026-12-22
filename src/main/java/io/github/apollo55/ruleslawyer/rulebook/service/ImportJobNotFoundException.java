package io.github.apollo55.ruleslawyer.rulebook.service;

import java.util.UUID;

/**
 * Thrown when an operation targets an import job ID that does not exist or has been evicted.
 */
public class ImportJobNotFoundException extends RuntimeException {

    private final UUID jobId;

    /**
     * Creates an exception for the missing import job identifier.
     *
     * @param jobId identifier of the import job that could not be found
     */
    public ImportJobNotFoundException(UUID jobId) {
        super("Import job not found: " + jobId);
        this.jobId = jobId;
    }

    public UUID getJobId() {
        return jobId;
    }
}
