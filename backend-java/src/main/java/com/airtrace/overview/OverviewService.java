package com.airtrace.overview;

import com.airtrace.alert.AlertService;
import com.airtrace.alert.AlertView;
import com.airtrace.station.StationService;
import com.airtrace.station.StationView;
import com.airtrace.fact.QualityService;
import com.airtrace.forecast.ForecastSummary;
import com.airtrace.forecast.ForecastSemantics;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.List;

@Service
public class OverviewService {

    private final StationService stationService;
    private final AlertService alertService;
    private final JdbcTemplate jdbc;
    private final QualityService qualityService;
    private final ObjectMapper objectMapper;

    public OverviewService(
            StationService stationService,
            AlertService alertService,
            JdbcTemplate jdbc,
            QualityService qualityService,
            ObjectMapper objectMapper
    ) {
        this.stationService = stationService;
        this.alertService = alertService;
        this.jdbc = jdbc;
        this.qualityService = qualityService;
        this.objectMapper = objectMapper;
    }

    public OverviewView overview(String parkId) {
        List<StationView> stations = stationService.list();
        int online = (int) stations.stream().filter(s -> "ONLINE".equals(s.status())).count();

        Double current = stationService.latestTarget("A01");
        Double peak = null;
        ForecastSemantics semantics = null;
        // A read-only overview must not create predictions or alerts on every refresh.
        OffsetDateTime latest = stationService.latestTs("A01");
        if (latest != null) {
            var summaries = jdbc.query("""
                    SELECT summary_json, semantics_json FROM forecast_run
                    WHERE station_id='A01' AND issued_at=? ORDER BY id DESC LIMIT 1
                    """, (rs, row) -> new String[]{rs.getString(1), rs.getString(2)}, latest);
            if (!summaries.isEmpty()) {
                try {
                    var saved = summaries.getFirst();
                    if (saved[1] != null) {
                        semantics = objectMapper.readValue(saved[1], ForecastSemantics.class);
                        peak = objectMapper.readValue(saved[0], ForecastSummary.class).peakP50();
                    }
                } catch (Exception ignored) {
                    // Legacy/malformed saved result is not displayed as a current forecast.
                }
            }
        }

        List<AlertView> alerts = alertService.list("OPEN", 5);
        int activeAlerts = alertService.countOpen();
        int critical = alertService.countOpenCritical();
        QualityService.Summary quality = qualityService.summary("A01");

        return new OverviewView(
                parkId == null || parkId.isBlank() ? "park-ql" : parkId,
                "齐鲁化工园区",
                OffsetDateTime.now(),
                new OverviewView.Kpi(
                        current,
                        peak,
                        activeAlerts,
                        critical,
                        quality.completeness(),
                        online,
                        stations.size()
                ),
                stations,
                alerts,
                quality,
                semantics
        );
    }

}
