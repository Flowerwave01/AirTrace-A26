package com.airtrace.forecast;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record ForecastRequest(
        String requestId,
        String stationId,
        OffsetDateTime issuedAt,
        List<Map<String, Object>> history,
        Map<String, Double> scenario
) {
}
