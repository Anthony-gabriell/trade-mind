package com.anthony.cryptointerpreter.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Root contract published once per day to static storage / CDN as {@code latest.json}.
 */
public record DailyMarketSnapshotDTO(
        int schemaVersion,
        Instant generatedAt,
        LocalDate marketDate,
        ScanStatsDTO stats,
        List<AssetAnalysisDTO> assets
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;
}
