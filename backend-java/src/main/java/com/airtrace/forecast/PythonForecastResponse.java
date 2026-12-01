package com.airtrace.forecast;

import java.util.List;

public record PythonForecastResponse(
        String requestId,
        String stationId,
        String modelVersion,
        String featureSchemaVersion,
        int stepMinutes,
        List<ForecastPoint> points,
        ForecastSummary summary,
        Double exceedanceProbability,
        List<Driver> drivers,
        int latencyMs,
        boolean degraded,
        ForecastSemantics semantics
) {
}
