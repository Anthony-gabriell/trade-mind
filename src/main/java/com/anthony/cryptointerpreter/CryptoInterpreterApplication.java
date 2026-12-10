package com.anthony.cryptointerpreter;

import com.anthony.cryptointerpreter.analysis.SnapshotGeneratorService;
import com.anthony.cryptointerpreter.config.ScannerProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@Slf4j
@SpringBootApplication
@EnableConfigurationProperties(ScannerProperties.class)
public class CryptoInterpreterApplication {

    public static void main(String[] args) {
        int exitCode = SpringApplication.exit(
                SpringApplication.run(CryptoInterpreterApplication.class, args)
        );
        System.exit(exitCode);
    }

    @Bean
    @ConditionalOnProperty(name = "trademind.runner.enabled", havingValue = "true", matchIfMissing = true)
    CommandLineRunner dailyScanRunner(SnapshotGeneratorService snapshotGeneratorService) {
        return args -> {
            log.info("Starting Trade Mind daily market scan...");
            var snapshot = snapshotGeneratorService.generateAndPublish();
            log.info("Daily scan published successfully: total={}, crypto={}, b3={}, failed={}, durationMs={}",
                    snapshot.stats().totalAssets(),
                    snapshot.stats().cryptoCount(),
                    snapshot.stats().b3Count(),
                    snapshot.stats().failedSymbols().size(),
                    snapshot.stats().durationMs());
        };
    }
}
