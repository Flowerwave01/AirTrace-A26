package com.airtrace.stream;

/** Only committed changes are dispatched to SSE subscribers. */
public record LiveEvent(String name, String stationId, Object data) { }
