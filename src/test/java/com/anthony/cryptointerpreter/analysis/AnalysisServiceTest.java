package com.anthony.cryptointerpreter.analysis;

import com.anthony.cryptointerpreter.dto.AssetAnalysisDTO;
import com.anthony.cryptointerpreter.dto.AssetMarketData;
import com.anthony.cryptointerpreter.dto.MarketType;
import com.anthony.cryptointerpreter.dto.PricePointDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class AnalysisServiceTest {

    private AnalysisService service;

    @BeforeEach
    void setUp() {
        service = new AnalysisService();
    }

    @Test
    void rsiShouldHandleEdgeCasesAndWilderSmoothing() {
        assertThat(service.calculateRSI(List.of())).isEqualByComparingTo("50.00");

        List<BigDecimal> flat = IntStream.range(0, 15)
                .mapToObj(i -> new BigDecimal("100"))
                .toList();
        assertThat(service.calculateRSI(flat)).isEqualByComparingTo("50.00");

        List<BigDecimal> straightUp = IntStream.range(0, 15)
                .mapToObj(i -> BigDecimal.valueOf(100 + i))
                .toList();
        assertThat(service.calculateRSI(straightUp)).isEqualByComparingTo("100.00");

        List<BigDecimal> straightDown = IntStream.range(0, 15)
                .mapToObj(i -> BigDecimal.valueOf(200 - i))
                .toList();
        assertThat(service.calculateRSI(straightDown)).isEqualByComparingTo("0.00");
    }

    @Test
    void volatilityShouldClassifyLowNormalAndHighPerMarket() {
        List<BigDecimal> calm = List.of(
                bd("100.0"), bd("100.4"), bd("100.1"), bd("100.5"), bd("100.3"), bd("100.6")
        );
        assertThat(service.classifyVolatility(calm, MarketType.B3)).isEqualTo("LOW");
        assertThat(service.classifyVolatility(calm, MarketType.CRYPTO)).isEqualTo("LOW");

        List<BigDecimal> wild = List.of(
                bd("100"), bd("108"), bd("99"), bd("112"), bd("101"), bd("115")
        );
        assertThat(service.classifyVolatility(wild, MarketType.B3)).isEqualTo("HIGH");
        assertThat(service.classifyVolatility(wild, MarketType.CRYPTO)).isEqualTo("HIGH");
    }

    @Test
    void riskRewardShouldBeStrongAtSupportAndPositiveOnBreakout() {
        // Price sitting right on support should NOT return 0.0 anymore
        double atSupport = service.calculateRiskReward(bd("100"), bd("100"), bd("106"));
        assertThat(atSupport).isGreaterThanOrEqualTo(3.0).isLessThanOrEqualTo(5.0);

        // Price breaking above resistance should NOT produce a negative ratio
        double breakout = service.calculateRiskReward(bd("112"), bd("100"), bd("110"));
        assertThat(breakout).isGreaterThan(0.0);
    }

    @Test
    void analyzeShouldProduceCompleteDiagnosticAndAnnotationsForB3InBrl() {
        List<BigDecimal> closes = List.of(
                bd("40.0"), bd("39.5"), bd("39.0"), bd("38.6"), bd("38.2"),
                bd("37.8"), bd("37.4"), bd("37.0"), bd("36.7"), bd("36.4"),
                bd("36.1"), bd("35.8"), bd("35.5"), bd("35.3"), bd("35.0")
        );
        List<BigDecimal> volumes = List.of(
                bd("1000"), bd("1000"), bd("1000"), bd("1000"), bd("2200")
        );
        List<PricePointDTO> series = List.of(
                new PricePointDTO("2026-12-08", bd("35.3")),
                new PricePointDTO("2026-12-09", bd("35.0"))
        );

        AssetMarketData b3Asset = new AssetMarketData(
                "PETR4",
                "PETR4",
                MarketType.B3,
                "BRL",
                bd("35.00"),
                bd("37.50"),
                bd("34.90"),
                bd("2200"),
                closes,
                volumes,
                series
        );

        AssetAnalysisDTO result = service.analyze(b3Asset);

        assertThat(result.market()).isEqualTo(MarketType.B3);
        assertThat(result.currency()).isEqualTo("BRL");
        assertThat(result.rsi()).isLessThan(bd("30"));
        assertThat(result.volumeProfile()).isEqualTo("HIGH");
        assertThat(result.opportunityScore()).isGreaterThanOrEqualTo(8.0);
        assertThat(result.summary()).doesNotContain("—");
        assertThat(result.actionPlan()).startsWith("ENTER:").contains("R$").doesNotContain("—");
        assertThat(result.annotations()).hasSize(2);
        assertThat(result.priceSeries()).hasSize(2);
    }

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }
}
