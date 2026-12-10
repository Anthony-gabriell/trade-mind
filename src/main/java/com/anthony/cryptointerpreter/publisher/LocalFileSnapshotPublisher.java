package com.anthony.cryptointerpreter.publisher;

import com.anthony.cryptointerpreter.config.ScannerProperties;
import com.anthony.cryptointerpreter.dto.DailyMarketSnapshotDTO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Publishes daily snapshots atomically to the local filesystem (temp file + atomic rename).
 * Used for local development, integration testing, and artifact auditing.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "trademind.publisher.mode", havingValue = "local", matchIfMissing = true)
public class LocalFileSnapshotPublisher implements SnapshotPublisher {

    private final ObjectMapper objectMapper;
    private final ScannerProperties properties;

    public LocalFileSnapshotPublisher(ObjectMapper objectMapper, ScannerProperties properties) {
        this.objectMapper = objectMapper.copy()
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.properties = properties;
    }

    @Override
    public void publish(DailyMarketSnapshotDTO snapshot) {
        Path outputDir = Path.of(properties.getPublisher().getLocalOutputDir()).toAbsolutePath().normalize();
        Path snapshotsDir = outputDir.resolve("snapshots");
        Path datedFile = snapshotsDir.resolve(snapshot.marketDate() + ".json");
        Path latestFile = outputDir.resolve("latest.json");

        try {
            Files.createDirectories(snapshotsDir);
            byte[] payload = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(snapshot);

            writeAtomically(datedFile, payload);
            writeAtomically(latestFile, payload);

            log.info("Published snapshot locally: {} and {} ({} bytes)", datedFile, latestFile, payload.length);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write snapshot files to " + outputDir, ex);
        }
    }

    private void writeAtomically(Path target, byte[] payload) throws IOException {
        Path tempFile = Files.createTempFile(target.getParent(), ".snapshot-", ".tmp");
        try {
            Files.write(tempFile, payload);
            try {
                Files.move(tempFile, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicUnsupported) {
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            Files.deleteIfExists(tempFile);
            throw ex;
        }
    }
}
