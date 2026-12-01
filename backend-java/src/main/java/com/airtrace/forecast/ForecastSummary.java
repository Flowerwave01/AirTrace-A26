package com.airtrace.forecast;

import java.time.OffsetDateTime;

public record ForecastSummary(
        double peakP50,
        OffsetDateTime peakTs,
        Double exceedanceProbability,
        double threshold
) {
}
