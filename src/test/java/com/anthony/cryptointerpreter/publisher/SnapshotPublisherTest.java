package com.anthony.cryptointerpreter.publisher;

import com.anthony.cryptointerpreter.client.RetrySupport;
import com.anthony.cryptointerpreter.config.ScannerProperties;
import com.anthony.cryptointerpreter.dto.DailyMarketSnapshotDTO;
import com.anthony.cryptointerpreter.dto.ScanStatsDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SnapshotPublisherTest {

    @Test
    void localPublisherShouldWriteLatestAndDatedSnapshotsAtomically(@TempDir Path tempDir) throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        ScannerProperties props = new ScannerProperties();
        props.getPublisher().setLocalOutputDir(tempDir.toString());

        LocalFileSnapshotPublisher publisher = new LocalFileSnapshotPublisher(mapper, props);

        DailyMarketSnapshotDTO snapshot = new DailyMarketSnapshotDTO(
                1,
                Instant.parse("2026-12-09T21:30:00Z"),
                LocalDate.of(2026, 12, 9),
                new ScanStatsDTO(0, 0, 0, List.of(), 120),
                List.of()
        );

        publisher.publish(snapshot);

        Path latest = tempDir.resolve("latest.json");
        Path dated = tempDir.resolve("snapshots/2026-12-09.json");

        assertThat(Files.exists(latest)).isTrue();
        assertThat(Files.exists(dated)).isTrue();
        assertThat(Files.readString(latest)).contains("\"schemaVersion\" : 1").contains("2026-12-09");
    }

    @Test
    void sigV4SignerShouldProduceDeterministicAuthorizationHeader() {
        URI uri = URI.create("https://example.r2.cloudflarestorage.com/trademind-data/latest.json");
        byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        Instant ts = Instant.parse("2026-12-09T21:30:00Z");

        AwsSigV4Signer.SignedHeaders first = AwsSigV4Signer.signPut(
                uri, body, "application/json", "public, max-age=300",
                "auto", "AKIAEXAMPLE", "SECRETEXAMPLE", ts
        );
        AwsSigV4Signer.SignedHeaders second = AwsSigV4Signer.signPut(
                uri, body, "application/json", "public, max-age=300",
                "auto", "AKIAEXAMPLE", "SECRETEXAMPLE", ts
        );

        assertThat(first.authorization()).isEqualTo(second.authorization());
        assertThat(first.authorization())
                .startsWith("AWS4-HMAC-SHA256 Credential=AKIAEXAMPLE/20261209/auto/s3/aws4_request, ")
                .contains("SignedHeaders=cache-control;content-type;host;x-amz-content-sha256;x-amz-date, Signature=");
        assertThat(first.amzDate()).isEqualTo("20261209T213000Z");
        assertThat(first.payloadSha256()).hasSize(64);
    }

    @Test
    void retrySupportShouldRedactSensitiveQueryParameters() {
        String raw = "GET https://brapi.dev/api/quote/PETR4?token=superSecret123&api_key=abc999 failed";
        String sanitized = RetrySupport.sanitize(raw);

        assertThat(sanitized).doesNotContain("superSecret123").doesNotContain("abc999");
        assertThat(sanitized).contains("token=[REDACTED]").contains("api_key=[REDACTED]");
    }
}
