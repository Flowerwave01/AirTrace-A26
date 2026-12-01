package com.airtrace.alert;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Demo rule settings. These values are not legal emission standards. */
@ConfigurationProperties("app.alert")
public record AlertSettings(@DefaultValue("true") boolean scanEnabled,
        @DefaultValue("5000") long scanIntervalMs,
        @DefaultValue("10") double trendThreshold,
        @DefaultValue("2") int missingSteps,
        @DefaultValue("4") int stuckSteps,
        @DefaultValue("0.000001") double stuckTolerance) { }
