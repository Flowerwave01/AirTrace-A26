package com.airtrace.fact;

import java.time.OffsetDateTime;

public record SeriesPoint(OffsetDateTime ts, Double value, String quality) {
}
