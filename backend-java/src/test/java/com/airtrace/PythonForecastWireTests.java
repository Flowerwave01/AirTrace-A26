package com.airtrace;

import com.airtrace.config.AppProperties;
import com.airtrace.forecast.ForecastRequest;
import com.airtrace.forecast.PythonForecastClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class PythonForecastWireTests {
    @Test
    void internalRequestUsesIsoStringsIncludingUntypedHistoryTimestamps() throws Exception {
        var body = new AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/v1/forecast", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"stationId\":\"A01\",\"stepMinutes\":15,\"points\":[]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            var mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                    .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
            var properties = new AppProperties(new AppProperties.Python(
                    "http://127.0.0.1:" + server.getAddress().getPort(), 500, 1500),
                    new AppProperties.Forecast(15, 24, 80), new AppProperties.Cors(List.of()));
            var client = new PythonForecastClient(properties, RestClient.builder(), mapper);
            OffsetDateTime ts = OffsetDateTime.parse("2026-10-31T08:00:00Z");
            client.forecast(new ForecastRequest("wire-test", "A01", ts,
                    List.of(Map.of("timestamp", ts, "rto_out_conc", 40)), Map.of()));
            var json = mapper.readTree(body.get());
            assertThat(json.path("issuedAt").isTextual()).isTrue();
            assertThat(json.path("history").get(0).path("timestamp").isTextual()).isTrue();
            assertThat(OffsetDateTime.parse(json.path("issuedAt").asText()).isEqual(ts)).isTrue();
        } finally {
            server.stop(0);
        }
    }
}
