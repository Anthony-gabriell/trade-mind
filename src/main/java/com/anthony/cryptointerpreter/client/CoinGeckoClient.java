package com.anthony.cryptointerpreter.client;

import com.anthony.cryptointerpreter.config.ScannerProperties;
import com.anthony.cryptointerpreter.dto.AssetMarketData;
import com.anthony.cryptointerpreter.dto.MarketFetchResult;
import com.anthony.cryptointerpreter.dto.MarketType;
import com.anthony.cryptointerpreter.dto.PricePointDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Slf4j
@Component
public class CoinGeckoClient implements MarketDataClient {

    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    /**
     * Ordered map of 25 liquid crypto assets mapped to CoinGecko coin IDs.
     */
    private static final Map<String, String> SYMBOL_TO_ID = createSymbolMap();

    private final RestClient restClient;
    private final ScannerProperties properties;

    public CoinGeckoClient(@Qualifier("coinGeckoRestClient") RestClient restClient,
                           ScannerProperties properties) {
        this.restClient = restClient;
        this.properties = properties;
    }

    @Override
    public MarketType getMarketType() {
        return MarketType.CRYPTO;
    }

    @Override
    public int expectedAssetCount() {
        return SYMBOL_TO_ID.size();
    }

    @Override
    public boolean isEnabled() {
        return properties.getScanner().isCryptoEnabled();
    }

    @Override
    public MarketFetchResult fetchMarketData() {
        ScannerProperties.ApiConfig cfg = properties.getCoingecko();
        String ids = String.join(",", SYMBOL_TO_ID.values());

        log.info("Fetching CoinGecko snapshot for {} crypto assets...", SYMBOL_TO_ID.size());

        List<Map<String, Object>> marketCoins = RetrySupport.executeWithRetry(
                "CoinGecko /coins/markets",
                cfg.getMaxRetries(),
                2_000L,
                () -> {
                    RestClient.RequestHeadersSpec<?> req = restClient.get()
                            .uri("/coins/markets?vs_currency=usd&ids={ids}", ids);
                    if (cfg.getApiKey() != null && !cfg.getApiKey().isBlank()) {
                        req = req.header("x-cg-demo-api-key", cfg.getApiKey());
                    }
                    return req.retrieve().body(new ParameterizedTypeReference<>() {});
                }
        );

        Map<String, Map<String, Object>> byId = new LinkedHashMap<>();
        if (marketCoins != null) {
            for (Map<String, Object> coin : marketCoins) {
                Object idObj = coin.get("id");
                if (idObj != null) {
                    byId.put(idObj.toString(), coin);
                }
            }
        }

        List<AssetMarketData> assets = new ArrayList<>();
        List<String> failed = new ArrayList<>();

        int processed = 0;
        for (Map.Entry<String, String> entry : SYMBOL_TO_ID.entrySet()) {
            String symbol = entry.getKey();
            String id = entry.getValue();
            Map<String, Object> coin = byId.get(id);

            if (coin == null) {
                log.warn("CoinGecko omitted {} ({}) from /coins/markets response", symbol, id);
                failed.add(symbol);
                continue;
            }

            try {
                BigDecimal currentPrice = parsePositive(coin.get("current_price"));
                if (currentPrice == null) {
                    log.warn("Invalid current_price for {}, skipping", symbol);
                    failed.add(symbol);
                    continue;
                }

                BigDecimal high24h = fallback(parsePositive(coin.get("high_24h")), currentPrice);
                BigDecimal low24h = fallback(parsePositive(coin.get("low_24h")), currentPrice);
                BigDecimal volume = fallback(parseNonNegative(coin.get("total_volume")), BigDecimal.ZERO);

                if (processed > 0) {
                    RetrySupport.sleepQuietly(cfg.getRequestDelayMs());
                }
                processed++;

                ChartHistory history = fetchMarketChart(id, cfg);
                String displaySymbol = symbol.replace("USDT", "");

                assets.add(new AssetMarketData(
                        symbol,
                        displaySymbol,
                        MarketType.CRYPTO,
                        "USD",
                        currentPrice,
                        high24h,
                        low24h,
                        volume,
                        history.closes(),
                        history.volumes(),
                        history.series()
                ));
            } catch (Exception ex) {
                log.warn("Skipping crypto {}: {}", symbol, RetrySupport.sanitize(ex.getMessage()));
                failed.add(symbol);
            }
        }

        log.info("CoinGecko fetch finished: {} succeeded, {} failed", assets.size(), failed.size());
        return new MarketFetchResult(List.copyOf(assets), List.copyOf(failed));
    }

    private ChartHistory fetchMarketChart(String coinId, ScannerProperties.ApiConfig cfg) {
        Map<String, List<List<Object>>> data = RetrySupport.executeWithRetry(
                "CoinGecko /coins/" + coinId + "/market_chart",
                cfg.getMaxRetries(),
                2_500L,
                () -> {
                    RestClient.RequestHeadersSpec<?> req = restClient.get()
                            .uri("/coins/{id}/market_chart?vs_currency=usd&days=15&interval=daily", coinId);
                    if (cfg.getApiKey() != null && !cfg.getApiKey().isBlank()) {
                        req = req.header("x-cg-demo-api-key", cfg.getApiKey());
                    }
                    return req.retrieve().body(new ParameterizedTypeReference<>() {});
                }
        );

        // Deduplicate by UTC date so trailing intraday point replaces or appends cleanly in order
        Map<String, BigDecimal> closesByDate = new LinkedHashMap<>();
        List<BigDecimal> volumes = new ArrayList<>();

        if (data != null) {
            List<List<Object>> prices = data.get("prices");
            if (prices != null) {
                for (List<Object> point : prices) {
                    if (point == null || point.size() < 2) continue;
                    Long epochMs = parseLong(point.get(0));
                    BigDecimal close = parsePositive(point.get(1));
                    if (epochMs != null && close != null) {
                        String date = Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.UTC).format(ISO_DATE);
                        closesByDate.put(date, close);
                    }
                }
            }

            List<List<Object>> vols = data.get("total_volumes");
            if (vols != null) {
                for (List<Object> point : vols) {
                    if (point == null || point.size() < 2) continue;
                    BigDecimal vol = parseNonNegative(point.get(1));
                    if (vol != null) {
                        volumes.add(vol);
                    }
                }
            }
        }

        List<PricePointDTO> series = closesByDate.entrySet().stream()
                .map(e -> new PricePointDTO(e.getKey(), e.getValue()))
                .collect(Collectors.toList());
        List<BigDecimal> closes = series.stream()
                .map(PricePointDTO::close)
                .collect(Collectors.toList());

        return new ChartHistory(List.copyOf(closes), List.copyOf(volumes), List.copyOf(series));
    }

    private static BigDecimal parsePositive(Object value) {
        BigDecimal parsed = parseNonNegative(value);
        return (parsed != null && parsed.compareTo(BigDecimal.ZERO) > 0) ? parsed : null;
    }

    private static BigDecimal parseNonNegative(Object value) {
        if (value == null) return null;
        try {
            BigDecimal bd = new BigDecimal(value.toString().trim());
            return bd.compareTo(BigDecimal.ZERO) >= 0 ? bd : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static Long parseLong(Object value) {
        if (value instanceof Number n) return n.longValue();
        if (value == null) return null;
        try {
            return (long) Double.parseDouble(value.toString().trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static BigDecimal fallback(BigDecimal primary, BigDecimal fallbackValue) {
        return primary != null ? primary : fallbackValue;
    }

    private static Map<String, String> createSymbolMap() {
        Map<String, String> map = new LinkedHashMap<>();
        // Tier 1 — mega caps
        map.put("BTCUSDT", "bitcoin");
        map.put("ETHUSDT", "ethereum");
        map.put("BNBUSDT", "binancecoin");
        map.put("SOLUSDT", "solana");
        map.put("XRPUSDT", "ripple");
        // Tier 2 — large caps
        map.put("ADAUSDT", "cardano");
        map.put("AVAXUSDT", "avalanche-2");
        map.put("DOGEUSDT", "dogecoin");
        map.put("DOTUSDT", "polkadot");
        map.put("POLUSDT", "polygon-ecosystem-token");
        // Tier 3 — mid caps
        map.put("LINKUSDT", "chainlink");
        map.put("LTCUSDT", "litecoin");
        map.put("UNIUSDT", "uniswap");
        map.put("ATOMUSDT", "cosmos");
        map.put("XLMUSDT", "stellar");
        // Tier 4 — established alts
        map.put("VETUSDT", "vechain");
        map.put("FILUSDT", "filecoin");
        map.put("TRXUSDT", "tron");
        map.put("ETCUSDT", "ethereum-classic");
        map.put("ALGOUSDT", "algorand");
        // Tier 5 — DeFi / L1 / gaming
        map.put("AAVEUSDT", "aave");
        map.put("SUIUSDT", "sui");
        map.put("SANDUSDT", "the-sandbox");
        map.put("MANAUSDT", "decentraland");
        map.put("AXSUSDT", "axie-infinity");
        return Map.copyOf(map);
    }

    private record ChartHistory(
            List<BigDecimal> closes,
            List<BigDecimal> volumes,
            List<PricePointDTO> series
    ) {
    }
}
