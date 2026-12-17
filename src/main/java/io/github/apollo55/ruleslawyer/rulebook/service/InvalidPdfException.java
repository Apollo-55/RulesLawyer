package io.github.apollo55.ruleslawyer.rulebook.service;

/**
 * Thrown when an uploaded PDF payload is empty, malformed, contains no pages, or fails extraction.
 */
public class InvalidPdfException extends RuntimeException {

    /**
     * Creates an exception with a descriptive validation or extraction failure message.
     *
     * @param message detail message explaining why the PDF could not be processed
     */
    public InvalidPdfException(String message) {
        super(message);
    }

    /**
     * Creates an exception wrapping an underlying I/O or extraction failure.
     *
     * @param message detail message explaining why the PDF could not be processed
     * @param cause   underlying exception that caused the failure
     */
    public InvalidPdfException(String message, Throwable cause) {
        super(message, cause);
    }
}
