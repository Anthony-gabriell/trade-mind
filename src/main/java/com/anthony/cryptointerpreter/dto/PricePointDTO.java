package com.anthony.cryptointerpreter.dto;

import java.math.BigDecimal;

public record PricePointDTO(
        String date,
        BigDecimal close
) {
}
