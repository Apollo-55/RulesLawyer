package io.github.apollo55.ruleslawyer.rulebook.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Retry helper for cloud PDF-to-Markdown REST API calls.
 *
 * <p>Retries HTTP {@code 429}, {@code 502}, {@code 503}, {@code 504}, and transient network
 * failures ({@link ResourceAccessException}) with {@code Retry-After} awareness and exponential
 * backoff bounded by an overall deadline. Non-retryable client errors ({@code 400}, {@code 401},
 * {@code 403}, {@code 404}, {@code 413}, {@code 422}, etc.) fail immediately with a sanitized
 * exception message that omits secrets and headers.
 */
final class CloudApiRetrySupport {

    private static final Logger log = LoggerFactory.getLogger(CloudApiRetrySupport.class);
    private static final Set<Integer> RETRYABLE_STATUS_CODES = Set.of(429, 502, 503, 504);
    private static final int MAX_ERROR_DETAIL_LENGTH = 240;

    private CloudApiRetrySupport() {}

    /**
     * Injectable sleep hook enabling deterministic unit tests without real delays.
     */
    @FunctionalInterface
    interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    /**
     * Sanitized exception raised when a cloud PDF extraction API call fails.
     */
    static final class CloudExtractionException extends RuntimeException {
        CloudExtractionException(String message, Throwable cause) {
            super(message, cause);
        }

        CloudExtractionException(String message) {
            super(message);
        }
    }

    /**
     * Executes {@code action} with bounded retries on transient errors and rate limits.
     *
     * @param providerName display name of the provider (for log and error messages)
     * @param operation    short description of the API step (e.g. {@code "file upload"})
     * @param deadline     overall timeout deadline across all attempts
     * @param retryConfig  retry and backoff settings
     * @param sleeper      sleep strategy
     * @param secret       optional API key to redact defensively if echoed in an error message
     * @param action       REST call to execute
     * @param <T>          return type of the API call
     * @return result of the successful API call
     * @throws CloudExtractionException if the call fails non-retryably, exhausts retries, times out, or is interrupted
     */
    static <T> T executeWithRetry(
            String providerName,
            String operation,
            Instant deadline,
            PdfExtractorProperties.CloudRetry retryConfig,
            Sleeper sleeper,
            String secret,
            Supplier<T> action
    ) {
        int maxRetries = Math.max(0, retryConfig != null ? retryConfig.getMaxRetries() : 4);
        long initialDelayMs = Math.max(10L, retryConfig != null ? retryConfig.getInitialRetryDelayMs() : 1000L);
        long maxDelayMs = Math.max(initialDelayMs, retryConfig != null ? retryConfig.getMaxRetryDelayMs() : 30_000L);

        for (int attempt = 0; ; attempt++) {
            checkInterruptAndDeadline(providerName, operation, deadline);
            try {
                return action.get();
            } catch (RestClientResponseException ex) {
                HttpStatusCode statusCode = ex.getStatusCode();
                int status = statusCode.value();
                String safeSummary = formatHttpFailure(providerName, operation, status, ex, secret);
                if (!RETRYABLE_STATUS_CODES.contains(status) || attempt >= maxRetries) {
                    throw new CloudExtractionException(safeSummary, ex);
                }
                long delayMs = resolveRetryDelayMs(ex.getResponseHeaders(), attempt, initialDelayMs, maxDelayMs);
                sleepBeforeRetry(providerName, operation, attempt + 1, maxRetries, status, delayMs, deadline, sleeper);
            } catch (ResourceAccessException ex) {
                String safeDetail = sanitizeMessage(ex.getMessage(), secret);
                String safeSummary = "%s %s network error: %s".formatted(providerName, operation, safeDetail);
                if (attempt >= maxRetries) {
                    throw new CloudExtractionException(safeSummary, ex);
                }
                long delayMs = computeExponentialBackoffMs(attempt, initialDelayMs, maxDelayMs);
                sleepBeforeRetry(providerName, operation, attempt + 1, maxRetries, -1, delayMs, deadline, sleeper);
            }
        }
    }

    static String sanitizeMessage(String rawMessage, String secret) {
        if (rawMessage == null || rawMessage.isBlank()) {
            return "no error detail";
        }
        String sanitized = rawMessage;
        if (secret != null && !secret.isBlank()) {
            sanitized = sanitized.replace(secret, "[REDACTED]");
        }
        sanitized = sanitized.replaceAll("(?i)Bearer\\s+\\S+", "Bearer [REDACTED]");
        sanitized = sanitized.replaceAll("\\s+", " ").strip();
        if (sanitized.length() > MAX_ERROR_DETAIL_LENGTH) {
            return sanitized.substring(0, MAX_ERROR_DETAIL_LENGTH - 3) + "...";
        }
        return sanitized;
    }

    private static void checkInterruptAndDeadline(String providerName, String operation, Instant deadline) {
        if (Thread.currentThread().isInterrupted()) {
            throw new CloudExtractionException(providerName + " " + operation + " interrupted");
        }
        if (Duration.between(Instant.now(), deadline).toMillis() <= 0) {
            throw new CloudExtractionException(providerName + " " + operation + " timed out");
        }
    }

    private static void sleepBeforeRetry(
            String providerName,
            String operation,
            int nextRetry,
            int maxRetries,
            int status,
            long delayMs,
            Instant deadline,
            Sleeper sleeper
    ) {
        long remainingMs = Duration.between(Instant.now(), deadline).toMillis();
        if (remainingMs <= 0) {
            throw new CloudExtractionException(providerName + " " + operation + " timed out before retry");
        }
        long boundedDelayMs = Math.min(delayMs, remainingMs);
        String reason = status > 0 ? "HTTP " + status : "network error";
        log.warn("{} {} failed with {}; retrying in {} ms (attempt {}/{})",
                providerName, operation, reason, boundedDelayMs, nextRetry, maxRetries);
        try {
            sleeper.sleep(boundedDelayMs);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new CloudExtractionException(providerName + " " + operation + " interrupted during retry wait", ie);
        }
    }

    private static long resolveRetryDelayMs(
            HttpHeaders headers,
            int attempt,
            long initialDelayMs,
            long maxDelayMs
    ) {
        if (headers != null) {
            String retryAfter = headers.getFirst(HttpHeaders.RETRY_AFTER);
            if (retryAfter != null && !retryAfter.isBlank()) {
                long parsed = parseRetryAfterMillis(retryAfter.trim());
                if (parsed >= 0) {
                    return Math.min(parsed, maxDelayMs);
                }
            }
        }
        return computeExponentialBackoffMs(attempt, initialDelayMs, maxDelayMs);
    }

    private static long parseRetryAfterMillis(String value) {
        try {
            long seconds = Long.parseLong(value);
            if (seconds < 0) {
                return -1L;
            }
            return seconds > Long.MAX_VALUE / 1000L ? Long.MAX_VALUE : seconds * 1000L;
        } catch (NumberFormatException ignored) {
            // Try HTTP-date format below.
        }
        try {
            ZonedDateTime retryAt = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME);
            long millis = Duration.between(Instant.now(), retryAt.toInstant()).toMillis();
            return Math.max(0L, millis);
        } catch (DateTimeParseException ignored) {
            return -1L;
        }
    }

    private static long computeExponentialBackoffMs(int attempt, long initialDelayMs, long maxDelayMs) {
        int shift = Math.min(attempt, 30);
        long multiplier = 1L << shift;
        if (initialDelayMs > maxDelayMs / multiplier) {
            return maxDelayMs;
        }
        return Math.min(maxDelayMs, initialDelayMs * multiplier);
    }

    private static String formatHttpFailure(
            String providerName,
            String operation,
            int status,
            RestClientResponseException ex,
            String secret
    ) {
        String body = ex.getResponseBodyAsString();
        if (body != null && !body.isBlank()) {
            return "%s %s failed with HTTP %d: %s".formatted(
                    providerName, operation, status, sanitizeMessage(body, secret)
            );
        }
        return "%s %s failed with HTTP %d (%s)".formatted(
                providerName, operation, status, sanitizeMessage(ex.getStatusText(), secret)
        );
    }
}
