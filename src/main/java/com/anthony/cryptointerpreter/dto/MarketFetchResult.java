package com.anthony.cryptointerpreter.dto;

import java.util.List;

public record MarketFetchResult(
        List<AssetMarketData> assets,
        List<String> failedSymbols
) {
}
