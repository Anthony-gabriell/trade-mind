package com.anthony.cryptointerpreter.client;

import com.anthony.cryptointerpreter.config.ScannerProperties;
import com.anthony.cryptointerpreter.dto.AssetMarketData;
import com.anthony.cryptointerpreter.dto.MarketFetchResult;
import com.anthony.cryptointerpreter.dto.MarketType;
import com.anthony.cryptointerpreter.dto.PricePointDTO;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Slf4j
@Component
public class BrapiClient implements MarketDataClient {

    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    /** 50 liquid B3 tickers grouped by segment. */
    private static final List<String> SYMBOLS = List.of(
            // Blue chips
            "PETR4", "VALE3", "ITUB4", "BBDC4", "BBAS3",
            "ABEV3", "WEGE3", "PRIO3", "BPAC11", "GGBR4",
            // Large caps
            "RENT3", "SUZB3", "RAIL3", "EQTL3", "VBBR3",
            "ELET3", "ELET6", "JBSS3", "LREN3", "SBSP3",
            // Mid caps
            "CSNA3", "CPLE6", "EMBR3", "MGLU3", "TOTS3",
            "HAPV3", "COGN3", "CYRE3", "MRVE3", "CCRO3",
            // Finance & insurance
            "FLRY3", "BRFS3", "NTCO3", "IRBR3", "TAEE11",
            "CSAN3", "CPFE3", "UGPA3", "RDOR3", "VIVT3",
            // Mixed / growth
            "KLBN11", "PETZ3", "YDUQ3", "MULT3", "BEEF3",
            "EGIE3", "TIMS3", "ENEV3", "CMIN3", "CMIG4"
    );

    private final RestClient restClient;
    private final ScannerProperties properties;

    public BrapiClient(@Qualifier("brapiRestClient") RestClient restClient,
                       ScannerProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    @Override
    public MarketType getMarketType() {
        return MarketType.B3;
    }

    @Override
    public int expectedAssetCount() {
        return SYMBOLS.size();
    }

    @Override
    public boolean isEnabled() {
        return properties.getScanner().isB3Enabled();
    }

    @Override
    public MarketFetchResult fetchMarketData() {
        ScannerProperties.BrapiConfig cfg = properties.getBrapi();
        List<AssetMarketData> assets = new ArrayList<>();
        List<String> failed = new ArrayList<>();

        log.info("Fetching Brapi snapshot for {} B3 stocks...", SYMBOLS.size());

        for (int i = 0; i < SYMBOLS.size(); i++) {
            String symbol = SYMBOLS.get(i);
            if (i > 0) {
                RetrySupport.sleepQuietly(cfg.getRequestDelayMs());
            }

            try {
                BrapiResponse response = RetrySupport.executeWithRetry(
                        "Brapi /quote/" + symbol,
                        cfg.getMaxRetries(),
                        1_000L,
                        () -> {
                            RestClient.RequestHeadersSpec<?> req = restClient.get()
                                    .uri("/quote/{symbol}?range=1mo&interval=1d", symbol);
                            if (cfg.getApiToken() != null && !cfg.getApiToken().isBlank()) {
                                req = req.header("Authorization", "Bearer " + cfg.getApiToken());
                            }
                            return req.retrieve().body(BrapiResponse.class);
                        }
                );

                if (response == null || response.getResults() == null || response.getResults().isEmpty()) {
                    log.warn("Brapi returned empty results for {}", symbol);
                    failed.add(symbol);
                    continue;
                }

                StockResult stock = response.getResults().get(0);
                AssetMarketData mapped = mapToMarketData(symbol, stock);
                if (mapped == null) {
                    log.warn("Brapi returned invalid price data for {}, skipping", symbol);
                    failed.add(symbol);
                    continue;
                }

                assets.add(mapped);
            } catch (Exception ex) {
                log.warn("Skipping B3 stock {}: {}", symbol, RetrySupport.sanitize(ex.getMessage()));
                failed.add(symbol);
            }
        }

        log.info("Brapi fetch finished: {} succeeded, {} failed", assets.size(), failed.size());
        return new MarketFetchResult(List.copyOf(assets), List.copyOf(failed));
    }

    private AssetMarketData mapToMarketData(String requestedSymbol, StockResult res) {
        String symbol = (res.getSymbol() != null && !res.getSymbol().isBlank())
                ? res.getSymbol().toUpperCase()
                : requestedSymbol;

        List<HistoryItem> sortedHistory = res.getHistoricalData() == null
                ? List.of()
                : res.getHistoricalData().stream()
                        .filter(h -> h != null && h.getClose() != null && h.getClose() > 0)
                        .sorted(Comparator.comparingLong(h -> h.getDate() != null ? h.getDate() : 0L))
                        .toList();

        BigDecimal currentPrice = positiveOrNull(res.getRegularMarketPrice());
        if (currentPrice == null && !sortedHistory.isEmpty()) {
            currentPrice = BigDecimal.valueOf(sortedHistory.getLast().getClose());
        }
        if (currentPrice == null) {
            return null;
        }

        HistoryItem latestCandle = sortedHistory.isEmpty() ? null : sortedHistory.getLast();
        BigDecimal high24h = firstPositive(
                positiveOrNull(res.getRegularMarketDayHigh()),
                latestCandle != null ? positiveOrNull(latestCandle.getHigh()) : null,
                currentPrice
        );
        BigDecimal low24h = firstPositive(
                positiveOrNull(res.getRegularMarketDayLow()),
                latestCandle != null ? positiveOrNull(latestCandle.getLow()) : null,
                currentPrice
        );
        if (high24h.compareTo(low24h) < 0) {
            high24h = currentPrice;
            low24h = currentPrice;
        }

        BigDecimal volume = res.getRegularMarketVolume() != null && res.getRegularMarketVolume() >= 0
                ? BigDecimal.valueOf(res.getRegularMarketVolume())
                : BigDecimal.ZERO;

        List<BigDecimal> closes = new ArrayList<>();
        List<BigDecimal> volumes = new ArrayList<>();
        List<PricePointDTO> series = new ArrayList<>();

        for (HistoryItem item : sortedHistory) {
            BigDecimal close = BigDecimal.valueOf(item.getClose());
            closes.add(close);
            if (item.getVolume() != null && item.getVolume() >= 0) {
                volumes.add(BigDecimal.valueOf(item.getVolume()));
            }
            String date = item.getDate() != null
                    ? Instant.ofEpochSecond(item.getDate()).atOffset(ZoneOffset.UTC).format(ISO_DATE)
                    : "";
            series.add(new PricePointDTO(date, close));
        }

        // Keep at most the most recent 20 trading days for chart payload compactness
        List<PricePointDTO> chartSeries = series.size() > 20
                ? series.subList(series.size() - 20, series.size())
                : series;

        return new AssetMarketData(
                symbol,
                symbol,
                MarketType.B3,
                "BRL",
                currentPrice,
                high24h,
                low24h,
                volume,
                List.copyOf(closes),
                List.copyOf(volumes),
                List.copyOf(chartSeries)
        );
    }

    private static BigDecimal positiveOrNull(Double value) {
        return (value != null && value > 0 && Double.isFinite(value))
                ? BigDecimal.valueOf(value)
                : null;
    }

    private static BigDecimal firstPositive(BigDecimal... candidates) {
        for (BigDecimal c : candidates) {
            if (c != null && c.compareTo(BigDecimal.ZERO) > 0) {
                return c;
            }
        }
        return BigDecimal.ZERO;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class BrapiResponse {
        private List<StockResult> results;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class StockResult {
        private String symbol;
        private Double regularMarketPrice;
        private Double regularMarketDayHigh;
        private Double regularMarketDayLow;
        private Double regularMarketVolume;

        @JsonProperty("historicalDataPrice")
        private List<HistoryItem> historicalData;
    }

    @Data
    @JsonIgnoreProperties(ignoreUnknown = true)
    private static class HistoryItem {
        private Long date;
        private Double high;
        private Double low;
        private Double close;
        private Double volume;
    }
}
