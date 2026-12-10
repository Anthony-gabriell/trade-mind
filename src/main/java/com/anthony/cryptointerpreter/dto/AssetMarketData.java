package com.anthony.cryptointerpreter.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Normalized market input for a single asset (Crypto or B3) produced by a {@code MarketDataClient}.
 */
public record AssetMarketData(
        String symbol,
        String displaySymbol,
        MarketType market,
        String currency,
        BigDecimal currentPrice,
        BigDecimal high24h,
        BigDecimal low24h,
        BigDecimal volume,
        List<BigDecimal> dailyCloses,
        List<BigDecimal> dailyVolumes,
        List<PricePointDTO> priceSeries
) {
}
