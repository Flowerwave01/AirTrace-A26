package com.airtrace.station;

import java.time.OffsetDateTime;

public record StationView(
        String stationId,
        String name,
        String status,
        Double latestVocs,
        OffsetDateTime latestTs
) {
}
