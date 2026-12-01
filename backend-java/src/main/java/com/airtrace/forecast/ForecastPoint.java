package com.airtrace.forecast;

import java.time.OffsetDateTime;

public record ForecastPoint(OffsetDateTime ts, double p10, double p50, double p90) {
}
