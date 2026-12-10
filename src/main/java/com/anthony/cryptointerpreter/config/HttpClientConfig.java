package com.anthony.cryptointerpreter.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration
public class HttpClientConfig {

    @Bean("coinGeckoRestClient")
    public RestClient coinGeckoRestClient(ScannerProperties props) {
        return buildRestClient(
                props.getCoingecko().getBaseUrl(),
                props.getCoingecko().getConnectTimeoutMs(),
                props.getCoingecko().getReadTimeoutMs()
        );
    }

    @Bean("brapiRestClient")
    public RestClient brapiRestClient(ScannerProperties props) {
        return buildRestClient(
                props.getBrapi().getBaseUrl(),
                props.getBrapi().getConnectTimeoutMs(),
                props.getBrapi().getReadTimeoutMs()
        );
    }

    private RestClient buildRestClient(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();

        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));

        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .defaultHeader("Accept", "application/json")
                .defaultHeader("User-Agent", "TradeMind-Engine/1.0")
                .build();
    }
}
