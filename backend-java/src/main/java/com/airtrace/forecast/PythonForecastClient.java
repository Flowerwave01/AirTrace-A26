package com.airtrace.forecast;

import com.airtrace.config.AppProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.time.OffsetDateTime;

@Component
public class PythonForecastClient {

    private static final Logger log = LoggerFactory.getLogger(PythonForecastClient.class);

    private final RestClient client;

    public PythonForecastClient(AppProperties properties, RestClient.Builder builder, ObjectMapper objectMapper) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.python().connectTimeoutMs());
        factory.setReadTimeout(properties.python().readTimeoutMs());
        this.client = builder
                .baseUrl(properties.python().baseUrl())
                .requestFactory(factory)
                .messageConverters(converters -> {
                    converters.removeIf(converter -> converter instanceof MappingJackson2HttpMessageConverter);
                    converters.add(new MappingJackson2HttpMessageConverter(objectMapper));
                })
                .build();
    }

    public PythonForecastResponse forecast(ForecastRequest request) {
        return client.post()
                .uri("/internal/v1/forecast")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(request)
                .retrieve()
                .body(PythonForecastResponse.class);
    }

    public boolean healthy() {
        try {
            Map<?, ?> body = client.get()
                    .uri("/health")
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(Map.class);
            return body != null && "UP".equals(body.get("status"));
        } catch (Exception ex) {
            log.debug("Python model service health check failed: {}", ex.getMessage());
            return false;
        }
    }

    public PythonForecastResponse historyReplay(String stationId, OffsetDateTime issuedAt, String scenario) {
        return client.get().uri(uri -> uri.path("/internal/v1/demo/history-segment")
                        .queryParam("stationId", stationId).queryParam("issuedAt", issuedAt.toString())
                        .queryParam("scenario", scenario).build())
                .accept(MediaType.APPLICATION_JSON).retrieve().body(PythonForecastResponse.class);
    }
}
