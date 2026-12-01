package com.airtrace.overview;

import com.airtrace.alert.AlertView;
import com.airtrace.station.StationView;
import com.airtrace.fact.QualityService;
import com.airtrace.forecast.ForecastSemantics;

import java.time.OffsetDateTime;
import java.util.List;

public record OverviewView(
        String parkId,
        String parkName,
        OffsetDateTime generatedAt,
        Kpi kpi,
        List<StationView> stations,
        List<AlertView> alerts,
        QualityService.Summary quality,
        ForecastSemantics forecastSemantics
) {

    public record Kpi(
            Double currentVocs,
            Double forecastPeak6h,
            int activeAlerts,
            int criticalAlerts,
            double completeness,
            int stationsOnline,
            int stationsTotal
    ) {
    }

}
