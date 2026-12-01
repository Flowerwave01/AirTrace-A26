package com.airtrace.alert;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

public record AlertView(
        String alertId,
        String stationId,
        String ruleCode,
        String curveMode,
        String level,
        OffsetDateTime dataTs,
        OffsetDateTime createdAt,
        Double value,
        Double threshold,
        String message,
        String status,
        OffsetDateTime ackAt,
        String ackOperator,
        String ackNote,
        OffsetDateTime closeAt,
        String closeOperator,
        String closeReason,
        Map<String, Object> evidence,
        List<Action> timeline
) {
    public record Action(String action, String operator, String note, OffsetDateTime at) { }
}
