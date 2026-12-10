package com.anthony.cryptointerpreter.publisher;

import com.anthony.cryptointerpreter.client.RetrySupport;
import com.anthony.cryptointerpreter.config.ScannerProperties;
import com.anthony.cryptointerpreter.dto.DailyMarketSnapshotDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;

/**
 * Publishes snapshots to Cloudflare R2 (or any S3-compatible object storage) using AWS SigV4.
 * Uploads the immutable dated archive first, then atomically updates {@code latest.json}.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "trademind.publisher.mode", havingValue = "r2")
public class R2SnapshotPublisher implements SnapshotPublisher {

    private static final String CONTENT_TYPE = "application/json; charset=utf-8";
    private static final String IMMUTABLE_CACHE = "public, max-age=31536000, immutable";

    private final ObjectMapper objectMapper;
    private final ScannerProperties properties;
    private final HttpClient httpClient;

    public R2SnapshotPublisher(ObjectMapper objectMapper, ScannerProperties properties) {
        this.objectMapper = objectMapper.copy()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.properties = properties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Override
    public void publish(DailyMarketSnapshotDTO snapshot) {
        ScannerProperties.R2Config cfg = properties.getPublisher().getR2();
        validateConfig(cfg);

        byte[] payload;
        try {
            payload = objectMapper.writeValueAsBytes(snapshot);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to serialize snapshot JSON", ex);
        }

        String datedKey = "snapshots/" + snapshot.marketDate() + ".json";
        String latestKey = "latest.json";

        // 1. Upload historical archive first
        putObject(cfg, datedKey, payload, IMMUTABLE_CACHE);
        // 2. Atomically promote latest.json pointer only after archive succeeds
        putObject(cfg, latestKey, payload, cfg.getCacheControl());

        log.info("Published snapshot to R2 bucket '{}': {} and {} ({} bytes)",
                cfg.getBucket(), datedKey, latestKey, payload.length);
    }

    private void putObject(ScannerProperties.R2Config cfg, String objectKey, byte[] payload, String cacheControl) {
        String normalizedEndpoint = cfg.getEndpoint().replaceAll("/+$", "");
        URI uri = URI.create(normalizedEndpoint + "/" + cfg.getBucket() + "/" + objectKey);

        long backoffMs = 1_500L;
        int maxAttempts = 3;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            AwsSigV4Signer.SignedHeaders signed = AwsSigV4Signer.signPut(
                    uri,
                    payload,
                    CONTENT_TYPE,
                    cacheControl,
                    cfg.getRegion(),
                    cfg.getAccessKeyId(),
                    cfg.getSecretAccessKey(),
                    Instant.now()
            );

            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", CONTENT_TYPE)
                    .header("x-amz-content-sha256", signed.payloadSha256())
                    .header("x-amz-date", signed.amzDate())
                    .header("Authorization", signed.authorization())
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(payload));

            if (cacheControl != null && !cacheControl.isBlank()) {
                reqBuilder.header("Cache-Control", cacheControl);
            }

            try {
                HttpResponse<String> response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    return;
                }
                boolean retryable = status == 429 || (status >= 500 && status < 600);
                if (!retryable || attempt == maxAttempts) {
                    throw new IllegalStateException("R2 PUT " + objectKey + " failed with HTTP " + status);
                }
                log.warn("R2 PUT {} returned HTTP {} (attempt {}/{}), retrying in {}ms",
                        objectKey, status, attempt, maxAttempts, backoffMs);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted during R2 upload", ie);
            } catch (IOException ex) {
                if (attempt == maxAttempts) {
                    throw new IllegalStateException("IO error during R2 PUT " + objectKey + ": " + ex.getMessage(), ex);
                }
                log.warn("R2 PUT {} IO error (attempt {}/{}), retrying in {}ms: {}",
                        objectKey, attempt, maxAttempts, backoffMs, ex.getMessage());
            }

            RetrySupport.sleepQuietly(backoffMs);
            backoffMs *= 2;
        }
    }

    private void validateConfig(ScannerProperties.R2Config cfg) {
        if (isBlank(cfg.getEndpoint()) || isBlank(cfg.getBucket())
                || isBlank(cfg.getAccessKeyId()) || isBlank(cfg.getSecretAccessKey())) {
            throw new IllegalStateException(
                    "R2 publisher requires R2_ENDPOINT, R2_BUCKET, R2_ACCESS_KEY_ID, and R2_SECRET_ACCESS_KEY");
        }
        URI endpoint = URI.create(cfg.getEndpoint());
        boolean isLocal = "localhost".equalsIgnoreCase(endpoint.getHost())
                || "127.0.0.1".equals(endpoint.getHost());
        if (!"https".equalsIgnoreCase(endpoint.getScheme()) && !isLocal) {
            throw new IllegalStateException("R2_ENDPOINT must use HTTPS");
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
