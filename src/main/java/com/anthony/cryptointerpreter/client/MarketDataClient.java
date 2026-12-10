package com.anthony.cryptointerpreter.client;

import com.anthony.cryptointerpreter.dto.MarketFetchResult;
import com.anthony.cryptointerpreter.dto.MarketType;

public interface MarketDataClient {

    MarketFetchResult fetchMarketData();

    MarketType getMarketType();

    int expectedAssetCount();

    boolean isEnabled();
}
