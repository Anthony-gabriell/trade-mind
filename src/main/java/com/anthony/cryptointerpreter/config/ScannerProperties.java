package com.anthony.cryptointerpreter.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "trademind")
public class ScannerProperties {

    private ApiConfig coingecko = new ApiConfig();
    private BrapiConfig brapi = new BrapiConfig();
    private ScannerConfig scanner = new ScannerConfig();
    private PublisherConfig publisher = new PublisherConfig();

    @Data
    public static class ApiConfig {
        private String baseUrl = "https://api.coingecko.com/api/v3";
        private String apiKey = "";
        private long requestDelayMs = 2200;
        private int maxRetries = 3;
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 15000;
    }

    @Data
    public static class BrapiConfig {
        private String baseUrl = "https://brapi.dev/api";
        private String apiToken = "";
        private long requestDelayMs = 250;
        private int maxRetries = 3;
        private int connectTimeoutMs = 5000;
        private int readTimeoutMs = 15000;
    }

    @Data
    public static class ScannerConfig {
        private boolean cryptoEnabled = true;
        private boolean b3Enabled = true;
        private int minAssets = 10;
        private double minSuccessRatio = 0.50;
    }

    @Data
    public static class PublisherConfig {
        private String mode = "local";
        private String localOutputDir = "./output";
        private R2Config r2 = new R2Config();
    }

    @Data
    public static class R2Config {
        private String endpoint = "";
        private String bucket = "";
        private String region = "auto";
        private String accessKeyId = "";
        private String secretAccessKey = "";
        private String cacheControl = "public, max-age=300, stale-while-revalidate=3600";
    }
}
