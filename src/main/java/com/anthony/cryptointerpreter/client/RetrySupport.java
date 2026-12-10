package com.anthony.cryptointerpreter.client;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;

import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Shared retry/backoff utility for outbound HTTP calls.
 * Retries transient network errors, HTTP 429, and HTTP 5xx while redacting sensitive query params from logs.
 */
@Slf4j
public final class RetrySupport {

    private static final Pattern SENSITIVE_PARAM_PATTERN =
            Pattern.compile("(?i)(token|api_?key|key|secret)=[^&\\s]+");

    private static final long MAX_RETRY_AFTER_MS = 60_000L;

    private RetrySupport() {
    }

    public static <T> T executeWithRetry(String operationName, int maxRetries, long initialBackoffMs, Supplier<T> action) {
        int attempts = Math.max(1, maxRetries);
        long backoffMs = Math.max(100L, initialBackoffMs);

        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                return action.get();
            } catch (HttpStatusCodeException ex) {
                int status = ex.getStatusCode().value();
                boolean retryable = status == 429 || (status >= 500 && status < 600);
                if (!retryable || attempt == attempts) {
                    throw new IllegalStateException(
                            operationName + " failed with HTTP " + status + ": " + sanitize(ex.getMessage()), ex);
                }
                long delayMs = resolveRetryDelayMs(ex.getResponseHeaders(), backoffMs);
                log.warn("{} returned HTTP {} (attempt {}/{}), retrying in {}ms",
                        operationName, status, attempt, attempts, delayMs);
                sleepQuietly(delayMs);
                backoffMs = Math.min(backoffMs * 2, MAX_RETRY_AFTER_MS);
            } catch (ResourceAccessException ex) {
                if (attempt == attempts) {
                    throw new IllegalStateException(
                            operationName + " network error: " + sanitize(ex.getMessage()), ex);
                }
                log.warn("{} transient network error (attempt {}/{}), retrying in {}ms: {}",
                        operationName, attempt, attempts, backoffMs, sanitize(ex.getMessage()));
                sleepQuietly(backoffMs);
                backoffMs = Math.min(backoffMs * 2, MAX_RETRY_AFTER_MS);
            }
        }
        throw new IllegalStateException(operationName + " exhausted retries");
    }

    public static void sleepQuietly(long millis) {
        if (millis <= 0) return;
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting between API calls", ie);
        }
    }

    public static String sanitize(String message) {
        if (message == null) return "unknown error";
        return SENSITIVE_PARAM_PATTERN.matcher(message).replaceAll("$1=[REDACTED]");
    }

    private static long resolveRetryDelayMs(HttpHeaders headers, long fallbackMs) {
        if (headers != null) {
            String retryAfter = headers.getFirst(HttpHeaders.RETRY_AFTER);
            if (retryAfter != null && !retryAfter.isBlank()) {
                try {
                    long seconds = Long.parseLong(retryAfter.trim());
                    if (seconds > 0) {
                        return Math.min(seconds * 1000L, MAX_RETRY_AFTER_MS);
                    }
                } catch (NumberFormatException ignored) {
                    // Fall back to exponential backoff
                }
            }
        }
        return fallbackMs;
    }
}
