package com.anthony.cryptointerpreter.analysis;

import com.anthony.cryptointerpreter.dto.AssetAnalysisDTO;
import com.anthony.cryptointerpreter.dto.AssetMarketData;
import com.anthony.cryptointerpreter.dto.ChartAnnotationDTO;
import com.anthony.cryptointerpreter.dto.MarketType;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure, stateless technical analysis engine for both Crypto and B3 assets.
 */
@Service
public class AnalysisService {

    private static final int RSI_PERIOD = 14;
    private static final int VOLATILITY_WINDOW = 14;
    private static final BigDecimal PROXIMITY_THRESHOLD = new BigDecimal("0.005");
    private static final BigDecimal HIGH_VOLUME_MULTIPLIER = new BigDecimal("1.5");
    private static final BigDecimal LOW_VOLUME_MULTIPLIER = new BigDecimal("0.7");
    private static final BigDecimal RSI_OVERBOUGHT = new BigDecimal("70");
    private static final BigDecimal STOP_LOSS_BUFFER = new BigDecimal("0.985");
    private static final BigDecimal BREAKOUT_MIN_EXTENSION = new BigDecimal("0.03");
    private static final double MAX_RISK_REWARD = 5.0;

    public AssetAnalysisDTO analyze(AssetMarketData data) {
        BigDecimal currentPrice = data.currentPrice();
        BigDecimal high24h = data.high24h();
        BigDecimal low24h = data.low24h();
        String currency = data.currency();

        BigDecimal rsi = calculateRSI(data.dailyCloses());
        String volumeProfile = classifyVolume(data.dailyVolumes());
        String volatilityLevel = classifyVolatility(data.dailyCloses(), data.market());
        double rrRatio = calculateRiskReward(currentPrice, low24h, high24h);
        double oppScore = calculateOpportunityScore(rsi, volumeProfile, rrRatio);

        boolean atResistance = isNearLevel(currentPrice, high24h);
        boolean brokeResistance = currentPrice.compareTo(high24h) > 0;
        boolean volumeHigh = "HIGH".equals(volumeProfile);
        boolean volumeLow = "LOW".equals(volumeProfile);
        boolean rsiOverbought = rsi.compareTo(RSI_OVERBOUGHT) > 0;

        List<String> signals = new ArrayList<>();
        if (atResistance && volumeLow) {
            signals.add("Fakeout Warning: Low buying pressure at resistance");
        }
        if (brokeResistance && volumeHigh) {
            signals.add("Breakout Confirmed: High institutional interest");
        }
        if (rsiOverbought && atResistance) {
            signals.add("Exhaustion Alert: Market overbought, expect correction");
        }

        String summary = buildSummary(oppScore, volatilityLevel, signals, rsi, volumeProfile, rrRatio);
        String actionPlan = buildActionPlan(oppScore, volatilityLevel, rrRatio, rsi, volumeProfile, low24h, high24h, currency);
        List<ChartAnnotationDTO> annotations = buildAnnotations(currentPrice, low24h, high24h, currency);

        return new AssetAnalysisDTO(
                data.symbol(),
                data.displaySymbol(),
                data.market(),
                currency,
                currentPrice,
                high24h,
                low24h,
                oppScore,
                rsi,
                volumeProfile,
                volatilityLevel,
                rrRatio,
                List.copyOf(signals),
                summary,
                actionPlan,
                annotations,
                data.priceSeries()
        );
    }

    /**
     * Computes standard 14-period Wilder RSI over chronological daily closes.
     */
    public BigDecimal calculateRSI(List<BigDecimal> closes) {
        if (closes == null || closes.size() < 2) {
            return new BigDecimal("50.00");
        }

        int totalDeltas = closes.size() - 1;
        int period = Math.min(RSI_PERIOD, totalDeltas);

        BigDecimal gainSum = BigDecimal.ZERO;
        BigDecimal lossSum = BigDecimal.ZERO;

        for (int i = 1; i <= period; i++) {
            BigDecimal change = closes.get(i).subtract(closes.get(i - 1));
            if (change.compareTo(BigDecimal.ZERO) > 0) {
                gainSum = gainSum.add(change);
            } else if (change.compareTo(BigDecimal.ZERO) < 0) {
                lossSum = lossSum.add(change.abs());
            }
        }

        BigDecimal periodBd = BigDecimal.valueOf(period);
        BigDecimal periodMinusOne = BigDecimal.valueOf(period - 1);
        BigDecimal avgGain = gainSum.divide(periodBd, 8, RoundingMode.HALF_UP);
        BigDecimal avgLoss = lossSum.divide(periodBd, 8, RoundingMode.HALF_UP);

        // Apply Wilder's smoothing for all subsequent candles beyond the initial period
        for (int i = period + 1; i < closes.size(); i++) {
            BigDecimal change = closes.get(i).subtract(closes.get(i - 1));
            BigDecimal gain = change.compareTo(BigDecimal.ZERO) > 0 ? change : BigDecimal.ZERO;
            BigDecimal loss = change.compareTo(BigDecimal.ZERO) < 0 ? change.abs() : BigDecimal.ZERO;

            avgGain = avgGain.multiply(periodMinusOne).add(gain).divide(periodBd, 8, RoundingMode.HALF_UP);
            avgLoss = avgLoss.multiply(periodMinusOne).add(loss).divide(periodBd, 8, RoundingMode.HALF_UP);
        }

        boolean noGain = avgGain.compareTo(BigDecimal.ZERO) == 0;
        boolean noLoss = avgLoss.compareTo(BigDecimal.ZERO) == 0;

        if (noGain && noLoss) return new BigDecimal("50.00");
        if (noLoss) return new BigDecimal("100.00");
        if (noGain) return new BigDecimal("0.00");

        BigDecimal rs = avgGain.divide(avgLoss, 8, RoundingMode.HALF_UP);
        return BigDecimal.valueOf(100)
                .subtract(BigDecimal.valueOf(100).divide(BigDecimal.ONE.add(rs), 2, RoundingMode.HALF_UP));
    }

    /**
     * Classifies volatility from the sample standard deviation of recent daily percentage returns,
     * calibrated per market (Crypto naturally has wider daily swings than B3 equities).
     */
    public String classifyVolatility(List<BigDecimal> closes, MarketType market) {
        if (closes == null || closes.size() < 3) {
            return "NORMAL";
        }

        int start = Math.max(1, closes.size() - VOLATILITY_WINDOW);
        List<Double> returnsPct = new ArrayList<>();

        for (int i = start; i < closes.size(); i++) {
            BigDecimal prev = closes.get(i - 1);
            BigDecimal curr = closes.get(i);
            if (prev.compareTo(BigDecimal.ZERO) <= 0 || curr.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            double pct = curr.subtract(prev)
                    .divide(prev, 8, RoundingMode.HALF_UP)
                    .doubleValue() * 100.0;
            returnsPct.add(pct);
        }

        if (returnsPct.size() < 2) {
            return "NORMAL";
        }

        double mean = returnsPct.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
        double variance = returnsPct.stream()
                .mapToDouble(r -> (r - mean) * (r - mean))
                .sum() / (returnsPct.size() - 1);
        double stdDevPct = Math.sqrt(variance);

        double lowThreshold = (market == MarketType.CRYPTO) ? 2.5 : 1.5;
        double highThreshold = (market == MarketType.CRYPTO) ? 5.5 : 3.5;

        if (stdDevPct < lowThreshold) return "LOW";
        if (stdDevPct > highThreshold) return "HIGH";
        return "NORMAL";
    }

    /**
     * Classifies latest volume against the historical average (up to 14 prior days).
     */
    public String classifyVolume(List<BigDecimal> volumes) {
        if (volumes == null || volumes.size() < 2) {
            return "AVERAGE";
        }

        int endHistorical = volumes.size() - 1;
        int startHistorical = Math.max(0, endHistorical - VOLATILITY_WINDOW);
        List<BigDecimal> historical = volumes.subList(startHistorical, endHistorical);
        BigDecimal currentVol = volumes.getLast();

        BigDecimal avgVol = historical.stream()
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(historical.size()), 8, RoundingMode.HALF_UP);

        if (avgVol.compareTo(BigDecimal.ZERO) <= 0) return "AVERAGE";
        if (currentVol.compareTo(avgVol.multiply(HIGH_VOLUME_MULTIPLIER)) > 0) return "HIGH";
        if (currentVol.compareTo(avgVol.multiply(LOW_VOLUME_MULTIPLIER)) < 0) return "LOW";
        return "AVERAGE";
    }

    /**
     * Risk/Reward = potential reward to target / risk to technical stop-loss.
     * Uses a 1.5% stop buffer below support so prices sitting near support reflect strong R/R,
     * and projects a measured-move extension during breakouts so R/R is never negative.
     */
    public double calculateRiskReward(BigDecimal price, BigDecimal support, BigDecimal resistance) {
        if (price == null || support == null || resistance == null
                || price.compareTo(BigDecimal.ZERO) <= 0) {
            return 0.0;
        }

        BigDecimal effectiveSupport = (support.compareTo(BigDecimal.ZERO) > 0 && price.compareTo(support) >= 0)
                ? support
                : price;
        BigDecimal stopLoss = effectiveSupport.multiply(STOP_LOSS_BUFFER);
        BigDecimal risk = price.subtract(stopLoss);

        if (risk.compareTo(BigDecimal.ZERO) <= 0) {
            return 0.0;
        }

        BigDecimal target;
        if (price.compareTo(resistance) < 0) {
            target = resistance;
        } else {
            BigDecimal range = resistance.subtract(support);
            BigDecimal minExtension = price.multiply(BREAKOUT_MIN_EXTENSION);
            BigDecimal extension = range.compareTo(minExtension) > 0 ? range : minExtension;
            target = price.add(extension);
        }

        BigDecimal reward = target.subtract(price);
        if (reward.compareTo(BigDecimal.ZERO) <= 0) {
            return 0.0;
        }

        double raw = reward.divide(risk, 4, RoundingMode.HALF_UP).doubleValue();
        double capped = Math.min(raw, MAX_RISK_REWARD);
        return Math.round(capped * 100.0) / 100.0;
    }

    /**
     * Weighted score (0.0 to 10.0): 35% RSI + 30% Volume + 35% Risk/Reward.
     */
    public double calculateOpportunityScore(BigDecimal rsi, String volumeProfile, double rrRatio) {
        double rsiVal = rsi.doubleValue();
        double rsiScore;
        if (rsiVal < 30) rsiScore = 10.0;
        else if (rsiVal < 40) rsiScore = 8.5;
        else if (rsiVal < 50) rsiScore = 4.0;
        else if (rsiVal < 60) rsiScore = 2.5;
        else if (rsiVal < 70) rsiScore = 1.5;
        else rsiScore = 0.5;

        double volumeScore = switch (volumeProfile) {
            case "HIGH" -> 10.0;
            case "AVERAGE" -> 8.0;
            default -> 1.0;
        };

        double rrScore;
        if (rrRatio >= 3.0) rrScore = 10.0;
        else if (rrRatio >= 2.0) rrScore = 8.0;
        else if (rrRatio >= 1.5) rrScore = 3.0;
        else if (rrRatio >= 1.0) rrScore = 2.0;
        else rrScore = 0.5;

        double total = (rsiScore * 0.35) + (volumeScore * 0.30) + (rrScore * 0.35);
        return Math.min(Math.round(total * 10.0) / 10.0, 10.0);
    }

    private List<ChartAnnotationDTO> buildAnnotations(BigDecimal currentPrice,
                                                      BigDecimal low24h,
                                                      BigDecimal high24h,
                                                      String currency) {
        List<ChartAnnotationDTO> annotations = new ArrayList<>();
        if (high24h != null && high24h.compareTo(BigDecimal.ZERO) > 0) {
            annotations.add(new ChartAnnotationDTO(
                    "RESISTANCE",
                    high24h,
                    "Resistência " + formatPrice(high24h, currency),
                    "#FF4444"
            ));
        }
        if (low24h != null && low24h.compareTo(BigDecimal.ZERO) > 0) {
            annotations.add(new ChartAnnotationDTO(
                    "SUPPORT",
                    low24h,
                    "Suporte " + formatPrice(low24h, currency),
                    "#00C851"
            ));
        }
        if (high24h != null && currentPrice.compareTo(high24h) > 0) {
            annotations.add(new ChartAnnotationDTO(
                    "BREAKOUT",
                    currentPrice,
                    "Rompimento acima de " + formatPrice(high24h, currency),
                    "#FFD700"
            ));
        } else if (low24h != null && currentPrice.compareTo(low24h) < 0) {
            annotations.add(new ChartAnnotationDTO(
                    "BREAKOUT",
                    currentPrice,
                    "Perda de suporte abaixo de " + formatPrice(low24h, currency),
                    "#FF00FF"
            ));
        }
        return List.copyOf(annotations);
    }

    private String buildSummary(double score, String volatility, List<String> signals,
                                BigDecimal rsi, String volumeProfile, double rrRatio) {
        if (!signals.isEmpty()) {
            String signalText = String.join(" | ", signals);
            String volNote = "HIGH".equals(volatility) ? " Volatilidade elevada aumenta o risco." : "";
            return signalText + "." + volNote;
        }

        if (score >= 8.0) {
            return String.format(
                    "Oportunidade de alto valor detectada. RSI %.1f + Volume %s + R/R %.2f:1 — todos os critérios alinhados.",
                    rsi.doubleValue(), translateVolume(volumeProfile), rrRatio);
        }
        if (score >= 6.0) {
            return String.format(
                    "Setup parcialmente alinhado (score %.1f/10). Um ou mais critérios ainda abaixo do ideal.",
                    score);
        }
        return String.format(
                "Sem vantagem estatística clara (score %.1f/10). Aguardando confluência.",
                score);
    }

    private String buildActionPlan(double score, String volatility, double rrRatio,
                                   BigDecimal rsi, String volumeProfile,
                                   BigDecimal support, BigDecimal resistance, String currency) {
        if (score >= 8.0) {
            String sizeNote = "HIGH".equals(volatility)
                    ? "Volatilidade ALTA — utilize 50% do tamanho padrão de posição."
                    : "Volatilidade controlada — tamanho padrão de posição aplicável.";
            return String.format(
                    "ENTER: R/R de %.2f:1 justifica exposição. Entrada próxima ao suporte %s. Stop-loss abaixo de %s. Alvo em %s. %s",
                    rrRatio,
                    formatPrice(support, currency),
                    formatPrice(support.multiply(STOP_LOSS_BUFFER), currency),
                    formatPrice(resistance, currency),
                    sizeNote);
        }

        if (score >= 6.0) {
            String missingGate = identifyWeakestGate(rsi, volumeProfile, rrRatio);
            return String.format(
                    "WAIT: Score %.1f/10. %s Monitore o alinhamento completo antes de entrar.",
                    score, missingGate);
        }

        if (score >= 4.0) {
            return String.format(
                    "REDUCE RISK: Score %.1f/10. R/R de %.2f:1 insuficiente. Evite novas entradas até R/R > 2.0 e RSI < 40.",
                    score, rrRatio);
        }

        return String.format(
                "STAY OUT: Score %.1f/10. Sem vantagem clara no preço atual (R/R %.2f:1).",
                score, rrRatio);
    }

    private String identifyWeakestGate(BigDecimal rsi, String volumeProfile, double rrRatio) {
        List<String> failing = new ArrayList<>();
        if (rsi.doubleValue() >= 40) {
            failing.add(String.format("RSI em %.1f (ideal < 40)", rsi.doubleValue()));
        }
        if ("LOW".equals(volumeProfile)) {
            failing.add("volume BAIXO (ideal Médio ou Alto)");
        }
        if (rrRatio < 2.0) {
            failing.add(String.format("R/R de %.2f:1 (ideal >= 2.0)", rrRatio));
        }
        return failing.isEmpty() ? "" : "Pendente: " + String.join(", ", failing) + ".";
    }

    private boolean isNearLevel(BigDecimal price, BigDecimal level) {
        if (price == null || level == null || level.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        BigDecimal diff = price.subtract(level).abs();
        BigDecimal threshold = level.multiply(PROXIMITY_THRESHOLD);
        return diff.compareTo(threshold) <= 0;
    }

    private String translateVolume(String volumeProfile) {
        return switch (volumeProfile) {
            case "HIGH" -> "Alto";
            case "AVERAGE" -> "Médio";
            case "LOW" -> "Baixo";
            default -> volumeProfile;
        };
    }

    public String formatPrice(BigDecimal price, String currency) {
        String prefix = "BRL".equalsIgnoreCase(currency) ? "R$ " : "$";
        if (price.compareTo(new BigDecimal("1000")) >= 0) {
            return prefix + price.divide(new BigDecimal("1000"), 1, RoundingMode.HALF_UP).toPlainString() + "k";
        }
        if (price.compareTo(BigDecimal.ONE) >= 0) {
            return prefix + price.setScale(2, RoundingMode.HALF_UP).toPlainString();
        }
        return prefix + price.setScale(4, RoundingMode.HALF_UP).toPlainString();
    }
}
