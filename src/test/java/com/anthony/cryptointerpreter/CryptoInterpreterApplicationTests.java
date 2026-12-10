package com.anthony.cryptointerpreter;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "trademind.runner.enabled=false",
        "trademind.publisher.mode=local"
})
class CryptoInterpreterApplicationTests {

    @Test
    void contextLoadsWithoutDatabase() {
    }
}
