package com.airtrace.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Python python,
        Forecast forecast,
        Cors cors
) {

    public record Python(String baseUrl, int connectTimeoutMs, int readTimeoutMs) {
    }

    public record Forecast(int stepMinutes, int horizonSteps, double threshold) {
    }

    public record Cors(List<String> allowedOrigins) {
    }
}
