package com.anthony.cryptointerpreter.dto;

import java.util.List;

public record ScanStatsDTO(
        int totalAssets,
        int cryptoCount,
        int b3Count,
        List<String> failedSymbols,
        long durationMs
) {
}
