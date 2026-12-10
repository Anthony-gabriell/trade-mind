package com.anthony.cryptointerpreter.publisher;

import com.anthony.cryptointerpreter.dto.DailyMarketSnapshotDTO;

public interface SnapshotPublisher {

    void publish(DailyMarketSnapshotDTO snapshot);
}
