package com.airtrace.fact;

import java.util.List;

public record SeriesResponse(
        String stationId,
        String step,
        String mode,
        List<String> metrics,
        List<SeriesPoint> points
) {
}
