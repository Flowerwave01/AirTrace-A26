package com.airtrace.forecast;

import java.time.OffsetDateTime;
import java.util.List;

public record ForecastView(
        String stationId,
        OffsetDateTime issuedAt,
        String modelVersion,
        String featureSchemaVersion,
        String horizon,
        int stepMinutes,
        boolean degraded,
        List<ForecastPoint> points,
        ForecastSummary summary,
        List<Driver> drivers,
        int latencyMs,
        ForecastSemantics semantics
) {
}
