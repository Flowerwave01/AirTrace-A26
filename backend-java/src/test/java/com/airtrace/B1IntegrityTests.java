package com.airtrace;

import com.airtrace.alert.AlertService;
import com.airtrace.alert.AlertView;
import com.airtrace.fact.FactTime;
import com.airtrace.fact.SeriesService;
import com.airtrace.forecast.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:integrity;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password="
})
@AutoConfigureMockMvc
class B1IntegrityTests {
    private static final String API = "/api/v1";
    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-10-31T08:00:30Z");
    private static final OffsetDateTime END = FactTime.bucket(NOW);
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @Autowired AlertService alerts;
    @Autowired com.airtrace.stream.SseHub hub;
    @MockitoBean PythonForecastClient python;
    @MockitoBean Clock clock;

    @BeforeEach
    void reset() {
        for (String table : List.of("station_monitor", "alert_action", "alert_event", "forecast_run", "ingest_issue", "source_reading", "ingest_batch", "fact_15min")) {
            jdbc.update("DELETE FROM " + table);
        }
        when(clock.instant()).thenReturn(NOW.toInstant());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        when(python.forecast(any())).thenThrow(new IllegalStateException("model deliberately unavailable in fallback test"));
    }

    private Map<String, Object> reading(OffsetDateTime ts, double target, boolean full) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("timestamp", ts.toString());
        if (full) SeriesService.ALLOWED_METRICS.forEach(key -> row.put(key, key.contains("pressure")?101.3:50.0));
        row.put("rto_out_conc", target);
        return row;
    }

    private JsonNode ingest(String station, List<Map<String, Object>> rows) throws Exception {
        return postJson("/ingest/readings", Map.of("stationId", station, "source", "JSON_STREAM",
                "batchId", "test-batch", "readings", rows), 200);
    }

    private JsonNode postJson(String path, Object body, int status) throws Exception {
        var result = mvc.perform(post(API + path).contentType("application/json")
                .content(mapper.writeValueAsBytes(body))).andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(status);
        return mapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    private JsonNode getJson(String path, int status) throws Exception {
        var result = mvc.perform(get(API + path)).andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(status);
        return mapper.readTree(result.getResponse().getContentAsString()).path("data");
    }

    @Test
    void alignmentPreservesPeakAndRetainsOffBoundaryRawObservations() throws Exception {
        var result = ingest("A01", List.of(reading(END.plusSeconds(60), 103.52, true),
                reading(END.plusMinutes(15).plusSeconds(61), 40, true)));
        assertThat(result.path("accepted").asInt()).isEqualTo(2);
        assertThat(result.path("rejected").asInt()).isZero();
        assertThat(result.path("unaligned").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT ts_utc FROM fact_15min", OffsetDateTime.class).isEqual(END)).isTrue();
        assertThat(jdbc.queryForObject("SELECT rto_out_conc FROM fact_15min", Double.class)).isEqualTo(103.52);
        assertThat(jdbc.queryForObject("SELECT alignment_offset_sec FROM fact_15min", Double.class)).isEqualTo(60);
        assertThat(jdbc.queryForObject("SELECT payload_json FROM ingest_issue", String.class)).contains("timestamp");
    }

    @Test
    void duplicateUpdateCountsAndPreservesOmittedFields() throws Exception {
        ingest("A01", List.of(reading(END, 40, true)));
        var result = ingest("A01", List.of(reading(END, 41, false), reading(END, 42, false)));
        assertThat(result.path("accepted").asInt()).isEqualTo(2);
        assertThat(result.path("duplicated").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fact_15min", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT ambient_temp FROM fact_15min", Double.class)).isEqualTo(50);
        assertThat(jdbc.queryForObject("SELECT quality FROM fact_15min", String.class)).isEqualTo("VALID");
        assertThat(jdbc.queryForObject("SELECT rto_out_conc FROM fact_15min", Double.class)).isEqualTo(42);
    }

    @Test
    void rowErrorsArePreservedAndDoNotDiscardValidRows() throws Exception {
        var missing = reading(END, 40, true);
        missing.remove("rto_out_conc");
        var badTime = reading(END, 40, true);
        badTime.put("timestamp", "not-a-time");
        var result = ingest("A01", List.of(missing, badTime, reading(END, 201, false), reading(END.minusMinutes(15), 40, false)));
        assertThat(result.path("accepted").asInt()).isEqualTo(2);
        assertThat(result.path("rejected").asInt()).isEqualTo(1);
        assertThat(result.path("quarantined").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ingest_issue", Integer.class)).isEqualTo(2);
        assertThat(getJson("/data-quality/summary", 200).path("validCount").asInt()).isZero();
    }

    @Test
    void qualityUsesCurrent96BucketsInsteadOfLifetimeCount() throws Exception {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 96; i++) {
            rows.add(reading(END.minusMinutes(15L * i), 40, true));
            rows.add(reading(END.minusDays(10).minusMinutes(15L * i), 40, true));
        }
        ingest("A01", rows);
        jdbc.update("DELETE FROM fact_15min WHERE ts_utc=?", END.minusMinutes(30));
        var quality = getJson("/data-quality/summary", 200);
        assertThat(quality.path("expectedCount").asInt()).isEqualTo(96);
        assertThat(quality.path("observedCount").asInt()).isEqualTo(95);
        assertThat(quality.path("completeness").asDouble()).isEqualTo(99.0);
        assertThat(quality.path("maxOffsetSec").asDouble()).isZero();
        jdbc.update("UPDATE fact_15min SET alignment_offset_sec=NULL WHERE ts_utc=?", END);
        assertThat(getJson("/data-quality/summary", 200).path("maxOffsetSec").isNull()).isTrue();
    }

    @Test
    void stationsWithoutDataOrWithStaleDataAreNotOnline() throws Exception {
        ingest("A01", List.of(reading(END, 40, true)));
        ingest("A02", List.of(reading(END.minusDays(6), 40, true)));
        var stations = getJson("/stations", 200);
        assertThat(stations.get(0).path("status").asText()).isEqualTo("ONLINE");
        assertThat(stations.get(1).path("status").asText()).isEqualTo("OFFLINE");
        assertThat(stations.get(2).path("status").asText()).isEqualTo("OFFLINE");
        assertThat(getJson("/park/overview", 200).path("kpi").path("stationsOnline").asInt()).isEqualTo(1);
    }

    @Test
    void fallbackUsesLastObservationPlus15Through360Minutes() throws Exception {
        ingest("A01", List.of(reading(END.minusMinutes(15), 80, true), reading(END, 81, true)));
        var result = getJson("/stations/A01/forecast", 200);
        assertThat(result.path("degraded").asBoolean()).isTrue();
        assertThat(result.path("modelVersion").asText()).isEqualTo("fallback-last-value-demo");
        assertThat(result.path("summary").path("exceedanceProbability").isNull()).isTrue();
        assertThat(result.path("semantics").path("mode").asText()).isEqualTo("LAST_VALUE_DEMO");
        assertThat(OffsetDateTime.parse(result.path("points").get(0).path("ts").asText()).isEqual(END.plusMinutes(15))).isTrue();
        assertThat(OffsetDateTime.parse(result.path("points").get(23).path("ts").asText()).isEqual(END.plusHours(6))).isTrue();
        assertThat(result.path("latencyMs").asInt()).isPositive();
        assertThat(result.path("semantics").path("trained").asBoolean()).isFalse();
        assertThat(result.path("drivers").isEmpty()).isTrue();
    }

    @Test
    void historicalIssuedAtAndGapsAreRejectedBeforeCallingPython() throws Exception {
        ingest("A01", List.of(reading(END, 40, true)));
        getJson("/stations/A01/forecast?issuedAt=not-a-date", 400);
        getJson("/stations/A01/forecast?issuedAt=2026-10-30T00:00:00Z", 400);
        ingest("A01", List.of(reading(END.minusMinutes(30), 40, true)));
        getJson("/stations/A01/forecast", 422);
        verifyNoInteractions(python);
    }

    private PythonForecastResponse response(ForecastRequest request, boolean badTime) {
        List<ForecastPoint> points = new ArrayList<>();
        for (int i = 1; i <= 24; i++) points.add(new ForecastPoint(
                request.issuedAt().plusMinutes(15L * i + (badTime ? 15 : 0)), 35, 40, 45));
        return new PythonForecastResponse(request.requestId(), request.stationId(), "persistence-b1", "fs-test",
                15, points, null, 0.1, List.of(), 1, false, ForecastSemantics.baseline());
    }

    @Test
    void validPythonForecastPassesAndMalformedTimelineFallsBack() throws Exception {
        ingest("A01", List.of(reading(END, 40, true)));
        doAnswer(inv -> response(inv.getArgument(0), false)).when(python).forecast(any());
        assertThat(getJson("/stations/A01/forecast", 200).path("degraded").asBoolean()).isFalse();
        doAnswer(inv -> response(inv.getArgument(0), true)).when(python).forecast(any());
        assertThat(getJson("/stations/A01/forecast", 200).path("degraded").asBoolean()).isTrue();
    }

    @Test
    void currentRuleIncludes80AndUpgradeReopensSameEventWithHistory() throws Exception {
        ingest("A01", List.of(reading(END, 80, true)));
        AlertView first = alerts.list("OPEN", 50).getFirst();
        assertThat(first.ruleCode()).isEqualTo("R1_CURRENT");
        assertThat(first.level()).isEqualTo("warning");
        alerts.acknowledge(first.alertId(), "alice", "已通知");
        ingest("A01", List.of(reading(END, 103.52, true)));
        AlertView upgraded = alerts.find(first.alertId());
        assertThat(upgraded.level()).isEqualTo("critical");
        assertThat(upgraded.status()).isEqualTo("OPEN");
        assertThat(upgraded.timeline()).extracting(AlertView.Action::action).containsExactly("CREATED", "ACK", "UPGRADED");
        assertThat(alerts.list(null, 50)).hasSize(1);
    }

    @Test
    void ackCloseAreValidatedIdempotentAndLeaveEvidence() throws Exception {
        ingest("A01", List.of(reading(END, 100, true)));
        String id = alerts.list("OPEN", 50).getFirst().alertId();
        postJson("/alerts/" + id + "/close", Map.of("operator", "alice", "reason", "已恢复"), 409);
        postJson("/alerts/" + id + "/close", Map.of("operator", "alice", "reason", ""), 400);
        postJson("/alerts/" + id + "/ack", Map.of("operator", "alice", "note", "已通知"), 200);
        postJson("/alerts/" + id + "/ack", Map.of("operator", "bob"), 200);
        var result = postJson("/alerts/" + id + "/close", Map.of("operator", "alice", "reason", "已恢复"), 200);
        assertThat(result.path("status").asText()).isEqualTo("CLOSED");
        assertThat(result.path("ackOperator").asText()).isEqualTo("alice");
        assertThat(result.path("closeReason").asText()).isEqualTo("已恢复");
        assertThat(result.path("timeline").size()).isEqualTo(3);
        postJson("/alerts/" + id + "/close", Map.of("operator", "bob", "reason", "重复"), 200);
        postJson("/alerts/" + id + "/ack", Map.of("operator", "alice"), 409);
        ingest("A01", List.of(reading(END, 101, true)));
        assertThat(alerts.list(null, 50)).hasSize(1);
        getJson("/alerts?status=INVALID", 400);
        postJson("/alerts/missing/ack", Map.of("operator", "alice"), 404);
    }

    @Test
    void overviewDoesNotCallPythonOrCreateForecasts() throws Exception {
        ingest("A01", List.of(reading(END, 40, true)));
        var result = getJson("/park/overview", 200);
        assertThat(result.path("kpi").path("forecastPeak6h").isNull()).isTrue();
        getJson("/park/overview", 200);
        verifyNoInteractions(python);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM forecast_run", Integer.class)).isZero();
        doAnswer(inv -> response(inv.getArgument(0), false)).when(python).forecast(any());
        getJson("/stations/A01/forecast", 200);
        assertThat(getJson("/park/overview", 200).path("kpi").path("forecastPeak6h").asDouble()).isEqualTo(40);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM forecast_run", Integer.class)).isEqualTo(1);
    }

    @Test
    void forecastRuleIncludes80AndUpgradesInsteadOfDuplicating() {
        var low = new ForecastView("A01", END, "persistence-b1", "fs-test", "6h", 15, false,
                List.of(new ForecastPoint(END.plusMinutes(15), 75, 80, 85)),
                new ForecastSummary(80, END.plusMinutes(15), 0.6, 80), List.of(), 1, ForecastSemantics.baseline());
        alerts.raiseForecastAlert(low);
        String id = alerts.list("OPEN", 50).getFirst().alertId();
        alerts.acknowledge(id, "alice", "已通知");
        var high = new ForecastView("A01", END.plusMinutes(15), "persistence-b1", "fs-test", "6h", 15, false,
                List.of(new ForecastPoint(END.plusMinutes(30), 85, 90, 95)),
                new ForecastSummary(90, END.plusMinutes(30), 0.8, 80), List.of(), 1, ForecastSemantics.baseline());
        alerts.raiseForecastAlert(high);
        assertThat(alerts.list(null, 50)).hasSize(1);
        assertThat(alerts.find(id).status()).isEqualTo("OPEN");
        assertThat(alerts.find(id).level()).isEqualTo("critical");
    }

    @Test
    void overviewCriticalCountIsNotLimitedToFiveDisplayedAlerts() throws Exception {
        alerts.raiseCurrentAlert("A01", 100.0, END);
        jdbc.update("UPDATE alert_event SET created_at=? WHERE station_id='A01'", END.minusDays(1));
        for (int i = 2; i <= 8; i++) alerts.raiseCurrentAlert("A0" + i, 80.0, END);
        var result = getJson("/park/overview", 200);
        assertThat(result.path("alerts").size()).isEqualTo(5);
        assertThat(result.path("kpi").path("criticalAlerts").asInt()).isEqualTo(1);
        assertThat(result.path("kpi").path("activeAlerts").asInt()).isEqualTo(8);
    }

    @Test
    void closedWarningCooldownDoesNotHideNewCriticalRisk() {
        alerts.raiseCurrentAlert("A01", 80.0, END);
        String id = alerts.list("OPEN", 50).getFirst().alertId();
        alerts.acknowledge(id, "alice", "notified");
        alerts.close(id, "alice", "handled");
        alerts.raiseCurrentAlert("A01", 100.0, END.plusMinutes(15));
        assertThat(alerts.list(null, 50)).hasSize(2);
        assertThat(alerts.list("OPEN", 50).getFirst().level()).isEqualTo("critical");
    }

    private PythonForecastResponse replayResponse(String station, OffsetDateTime issued, String scenario) {
        List<ForecastPoint> points = new ArrayList<>();
        for (int i = 1; i <= 24; i++) {
            double value = "exceedance".equals(scenario) && i >= 12 ? 91 : 40;
            points.add(new ForecastPoint(issued.plusMinutes(i * 15L), value, value, value));
        }
        var semantics = new ForecastSemantics(false, "not-applicable-replay", "not-available", "not-available",
                List.of("rto_out_conc"), "Historical playback, not prediction", "HISTORY_REPLAY", true,
                Map.of("scenario", scenario, "dataset", "vocs_dataset.csv", "valuesUnchanged", true),
                BacktestStatus.notRun(), "RESERVED");
        return new PythonForecastResponse("replay-test", station, "history-replay-v1", "replay-schema", 15,
                points, null, null, List.of(), 1, false, semantics);
    }

    @Test
    void explicitReplayWorksWithoutFactsAndPreservesProvenanceInAlertAndDatabase() throws Exception {
        var stream=mvc.perform(get(API+"/stream").param("stationId","A01")).andReturn();
        doAnswer(inv -> replayResponse(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)))
                .when(python).historyReplay(any(), any(), any());
        var curve = getJson("/stations/A01/demo/history-replay?scenario=exceedance", 200);
        assertThat(curve.path("semantics").path("mode").asText()).isEqualTo("HISTORY_REPLAY");
        assertThat(curve.path("semantics").path("isDemo").asBoolean()).isTrue();
        assertThat(curve.path("summary").path("exceedanceProbability").isNull()).isTrue();
        var event = alerts.list("OPEN", 50).getFirst();
        assertThat(event.message()).contains("历史回放", "非模型");
        assertThat(event.evidence().get("semantics").toString()).contains("HISTORY_REPLAY");
        assertThat(jdbc.queryForObject("SELECT semantics_json FROM forecast_run", String.class)).contains("HISTORY_REPLAY");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fact_15min", Integer.class)).isZero();
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
        while(!stream.getResponse().getContentAsString().contains("event:forecast.updated") && System.nanoTime()<deadline) Thread.sleep(10);
        assertThat(stream.getResponse().getContentAsString()).contains("event:forecast.updated","HISTORY_REPLAY","history-replay-v1");
        hub.close();
        getJson("/stations/A01/demo/history-replay?scenario=unknown", 400);
    }

    @Test
    void replayNormalScenarioDoesNotRaiseForecastAlertAndOverviewKeepsLabel() throws Exception {
        ingest("A01", List.of(reading(END, 40, true)));
        doAnswer(inv -> replayResponse(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2)))
                .when(python).historyReplay(any(), any(), any());
        getJson("/stations/A01/demo/history-replay?scenario=normal", 200);
        assertThat(alerts.list("OPEN", 50)).isEmpty();
        assertThat(getJson("/park/overview", 200).path("forecastSemantics").path("mode").asText()).isEqualTo("HISTORY_REPLAY");
    }

    @Test
    void backtestPlaceholderUsesNullRatherThanZeroAndReplayFailureIs503() throws Exception {
        var backtest = getJson("/system/backtest", 200);
        assertThat(backtest.path("status").asText()).isEqualTo("NOT_RUN");
        for (String key : List.of("smape6h", "r2", "mae6h", "eventF1", "eventRecall")) {
            assertThat(backtest.path(key).isNull()).isTrue();
        }
        doThrow(new IllegalStateException("replay unavailable")).when(python).historyReplay(any(), any(), any());
        getJson("/stations/A01/demo/history-replay", 503);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM forecast_run", Integer.class)).isZero();
    }
}
