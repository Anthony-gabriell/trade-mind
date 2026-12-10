package com.anthony.cryptointerpreter.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Complete pre-computed analysis for a single asset published inside the daily snapshot JSON.
 */
public record AssetAnalysisDTO(
        String symbol,
        String displaySymbol,
        MarketType market,
        String currency,
        BigDecimal currentPrice,
        BigDecimal high24h,
        BigDecimal low24h,
        double opportunityScore,
        BigDecimal rsi,
        String volumeProfile,
        String volatilityLevel,
        double riskRewardRatio,
        List<String> signals,
        String summary,
        String actionPlan,
        List<ChartAnnotationDTO> annotations,
        List<PricePointDTO> priceSeries
) {
}
