package com.anthony.cryptointerpreter.analysis;

import com.anthony.cryptointerpreter.client.MarketDataClient;
import com.anthony.cryptointerpreter.config.ScannerProperties;
import com.anthony.cryptointerpreter.dto.AssetMarketData;
import com.anthony.cryptointerpreter.dto.DailyMarketSnapshotDTO;
import com.anthony.cryptointerpreter.dto.MarketFetchResult;
import com.anthony.cryptointerpreter.dto.MarketType;
import com.anthony.cryptointerpreter.dto.PricePointDTO;
import com.anthony.cryptointerpreter.publisher.SnapshotPublisher;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SnapshotGeneratorServiceTest {

    private final AnalysisService analysisService = new AnalysisService();

    @Test
    void shouldAbortPublishWhenValidAssetsFallBelowThreshold() {
        AtomicReference<DailyMarketSnapshotDTO> published = new AtomicReference<>();
        SnapshotPublisher publisher = published::set;

        MarketDataClient failingClient = new StubClient(MarketType.CRYPTO, 25,
                new MarketFetchResult(List.of(), List.of("BTCUSDT", "ETHUSDT")));

        ScannerProperties props = new ScannerProperties();
        props.getScanner().setMinAssets(5);
        props.getScanner().setMinSuccessRatio(0.5);

        SnapshotGeneratorService generator = new SnapshotGeneratorService(
                List.of(failingClient), analysisService, publisher, props);

        assertThatThrownBy(generator::generateAndPublish)
                .isInstanceOf(SnapshotValidationException.class);
        assertThat(published.get()).isNull();
    }

    @Test
    void shouldSortByScoreDescendingAndIsolateProviderCrash() {
        AtomicReference<DailyMarketSnapshotDTO> published = new AtomicReference<>();
        SnapshotPublisher publisher = published::set;

        AssetMarketData strong = sampleAsset("BTCUSDT", MarketType.CRYPTO, "USD", "100", "108", "100",
                List.of("115", "113", "111", "109", "107", "105", "103", "101", "100"),
                List.of("100", "100", "250"));
        AssetMarketData weak = sampleAsset("ETHUSDT", MarketType.CRYPTO, "USD", "108", "108", "100",
                List.of("90", "92", "94", "96", "98", "100", "103", "106", "108"),
                List.of("200", "200", "50"));

        MarketDataClient cryptoClient = new StubClient(MarketType.CRYPTO, 2,
                new MarketFetchResult(List.of(weak, strong), List.of()));
        MarketDataClient crashingB3Client = new MarketDataClient() {
            @Override
            public MarketFetchResult fetchMarketData() {
                throw new RuntimeException("Simulated outage");
            }

            @Override
            public MarketType getMarketType() {
                return MarketType.B3;
            }

            @Override
            public int expectedAssetCount() {
                return 2;
            }

            @Override
            public boolean isEnabled() {
                return true;
            }
        };

        ScannerProperties props = new ScannerProperties();
        props.getScanner().setMinAssets(2);
        props.getScanner().setMinSuccessRatio(0.5);

        SnapshotGeneratorService generator = new SnapshotGeneratorService(
                List.of(cryptoClient, crashingB3Client), analysisService, publisher, props);

        DailyMarketSnapshotDTO snapshot = generator.generateAndPublish();

        assertThat(published.get()).isNotNull();
        assertThat(snapshot.assets()).hasSize(2);
        assertThat(snapshot.assets().get(0).symbol()).isEqualTo("BTCUSDT");
        assertThat(snapshot.assets().get(1).symbol()).isEqualTo("ETHUSDT");
        assertThat(snapshot.stats().failedSymbols()).contains("B3_PROVIDER_ERROR");
    }

    private static AssetMarketData sampleAsset(String symbol, MarketType market, String currency,
                                               String price, String high, String low,
                                               List<String> closes, List<String> volumes) {
        List<BigDecimal> closeList = closes.stream().map(BigDecimal::new).toList();
        List<BigDecimal> volList = volumes.stream().map(BigDecimal::new).toList();
        return new AssetMarketData(
                symbol,
                symbol.replace("USDT", ""),
                market,
                currency,
                new BigDecimal(price),
                new BigDecimal(high),
                new BigDecimal(low),
                volList.getLast(),
                closeList,
                volList,
                List.of(new PricePointDTO("2026-12-09", new BigDecimal(price)))
        );
    }

    private record StubClient(MarketType type, int expected, MarketFetchResult result) implements MarketDataClient {
        @Override
        public MarketFetchResult fetchMarketData() {
            return result;
        }

        @Override
        public MarketType getMarketType() {
            return type;
        }

        @Override
        public int expectedAssetCount() {
            return expected;
        }

        @Override
        public boolean isEnabled() {
            return true;
        }
    }
}
