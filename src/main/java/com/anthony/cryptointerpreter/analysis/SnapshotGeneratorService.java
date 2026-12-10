package com.anthony.cryptointerpreter.analysis;

import com.anthony.cryptointerpreter.client.MarketDataClient;
import com.anthony.cryptointerpreter.config.ScannerProperties;
import com.anthony.cryptointerpreter.dto.AssetAnalysisDTO;
import com.anthony.cryptointerpreter.dto.AssetMarketData;
import com.anthony.cryptointerpreter.dto.DailyMarketSnapshotDTO;
import com.anthony.cryptointerpreter.dto.MarketFetchResult;
import com.anthony.cryptointerpreter.dto.MarketType;
import com.anthony.cryptointerpreter.dto.ScanStatsDTO;
import com.anthony.cryptointerpreter.publisher.SnapshotPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Orchestrates the daily market scan, validates minimum health thresholds,
 * and publishes the immutable snapshot atomically (never overwriting production with empty/broken data).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SnapshotGeneratorService {

    private static final ZoneId MARKET_ZONE = ZoneId.of("America/Sao_Paulo");

    private final List<MarketDataClient> marketDataClients;
    private final AnalysisService analysisService;
    private final SnapshotPublisher snapshotPublisher;
    private final ScannerProperties properties;

    public DailyMarketSnapshotDTO generateAndPublish() {
        long startNanos = System.nanoTime();
        List<AssetAnalysisDTO> analyzedAssets = new ArrayList<>();
        List<String> failedSymbols = new ArrayList<>();
        int expectedTotal = 0;

        for (MarketDataClient client : marketDataClients) {
            if (!client.isEnabled()) {
                log.info("Skipping disabled market provider: {}", client.getMarketType());
                continue;
            }
            expectedTotal += client.expectedAssetCount();

            try {
                MarketFetchResult fetchResult = client.fetchMarketData();
                failedSymbols.addAll(fetchResult.failedSymbols());

                for (AssetMarketData marketData : fetchResult.assets()) {
                    try {
                        analyzedAssets.add(analysisService.analyze(marketData));
                    } catch (Exception ex) {
                        log.warn("Analysis failed for {}: {}", marketData.symbol(), ex.getMessage());
                        failedSymbols.add(marketData.symbol());
                    }
                }
            } catch (Exception ex) {
                log.error("Market provider {} failed completely: {}", client.getMarketType(), ex.getMessage());
                failedSymbols.add(client.getMarketType().name() + "_PROVIDER_ERROR");
            }
        }

        analyzedAssets.sort(
                Comparator.comparingDouble(AssetAnalysisDTO::opportunityScore).reversed()
                        .thenComparing(AssetAnalysisDTO::symbol)
        );

        validateIntegrity(analyzedAssets.size(), expectedTotal);

        int cryptoCount = (int) analyzedAssets.stream().filter(a -> a.market() == MarketType.CRYPTO).count();
        int b3Count = (int) analyzedAssets.stream().filter(a -> a.market() == MarketType.B3).count();
        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;

        Instant now = Instant.now();
        LocalDate marketDate = now.atZone(MARKET_ZONE).toLocalDate();

        DailyMarketSnapshotDTO snapshot = new DailyMarketSnapshotDTO(
                DailyMarketSnapshotDTO.CURRENT_SCHEMA_VERSION,
                now,
                marketDate,
                new ScanStatsDTO(
                        analyzedAssets.size(),
                        cryptoCount,
                        b3Count,
                        List.copyOf(failedSymbols),
                        durationMs
                ),
                List.copyOf(analyzedAssets)
        );

        snapshotPublisher.publish(snapshot);
        return snapshot;
    }

    private void validateIntegrity(int validCount, int expectedTotal) {
        ScannerProperties.ScannerConfig cfg = properties.getScanner();

        if (validCount == 0) {
            throw new SnapshotValidationException(
                    "Scan produced 0 valid assets — aborting publish to protect existing snapshot.");
        }

        if (validCount < cfg.getMinAssets()) {
            throw new SnapshotValidationException(String.format(
                    "Scan produced only %d valid assets (minimum required: %d) — aborting publish.",
                    validCount, cfg.getMinAssets()));
        }

        if (expectedTotal > 0) {
            double ratio = (double) validCount / expectedTotal;
            if (ratio < cfg.getMinSuccessRatio()) {
                throw new SnapshotValidationException(String.format(
                        "Scan success ratio %.2f (%d/%d) is below minimum threshold %.2f — aborting publish.",
                        ratio, validCount, expectedTotal, cfg.getMinSuccessRatio()));
            }
        }
    }
}
