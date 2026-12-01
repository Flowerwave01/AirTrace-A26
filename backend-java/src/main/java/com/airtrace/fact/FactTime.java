package com.airtrace.fact;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** One observation per native 15-minute bucket. No display interpolation here. */
public final class FactTime {
    private FactTime() { }

    public static OffsetDateTime bucket(OffsetDateTime timestamp) {
        long seconds = Math.floorDiv(timestamp.toEpochSecond(), 900) * 900;
        return java.time.Instant.ofEpochSecond(seconds).atOffset(ZoneOffset.UTC);
    }
}
