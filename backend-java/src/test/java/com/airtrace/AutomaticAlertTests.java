package com.airtrace;

import com.airtrace.alert.*;
import com.airtrace.fact.*;
import com.airtrace.stream.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:autoalerts;MODE=PostgreSQL;DB_CLOSE_DELAY=-1"})
@AutoConfigureMockMvc
class AutomaticAlertTests {
    static final OffsetDateTime T=OffsetDateTime.parse("2026-11-01T10:00:00Z");
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired IngestService ingest;
    @Autowired AlertScanner scanner;
    @Autowired AlertService alerts;
    @Autowired MonitoringRegistry monitoring;
    @Autowired SseHub hub;
    @Autowired ApplicationEventPublisher events;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean Clock clock;
    @BeforeEach void reset() {
        hub.close();
        for(String table:List.of("station_monitor","alert_action","alert_event","forecast_run","ingest_issue","source_reading","ingest_batch","fact_15min")) jdbc.update("DELETE FROM "+table);
        now(T.plusMinutes(2));
    }
    void now(OffsetDateTime time) { when(clock.instant()).thenReturn(time.toInstant()); when(clock.getZone()).thenReturn(ZoneOffset.UTC); }
    void gas(String station,OffsetDateTime time,double value) {
        ingest.ingest(new IngestRequest(station,"JSON_STREAM",null,List.of(Map.of("timestamp",time.toString(),"rto_out_conc",value)),"gas-"+station,"GAS",null));
    }
    void series(double... values) {
        for(int i=0;i<values.length;i++) gas("A01",T.minusMinutes(15L*(values.length-1-i)),values[i]);
    }
    List<AlertView> rule(String rule) { return alerts.list(null,200).stream().filter(a -> a.ruleCode().equals(rule)).toList(); }
    JsonNode data(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,int code) throws Exception {
        var response=mvc.perform(request).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(code);
        return mapper.readTree(response.getContentAsString()).path("data");
    }
    @Test void olsTrendUsesFiveRealConsecutivePointsAndItsOwnThreshold() {
        series(40,43,46,49,52);
        var scan=scanner.scanLive("A01");
        assertThat(scan.slopePerHour()).isCloseTo(12,within(1e-8));
        assertThat(rule("R3_TREND")).hasSize(1);
        assertThat(rule("R3_TREND").getFirst().threshold()).isEqualTo(10);
        assertThat(rule("R3_TREND").getFirst().level()).isEqualTo("attention");
        assertThat(rule("R3_TREND").getFirst().evidence()).containsEntry("evaluationMode","LIVE_RULE_SCAN");
    }
    @Test void trendSkipsGapsAndNeverFillsMissingPoints() {
        gas("A01",T.minusMinutes(75),20); gas("A01",T.minusMinutes(60),30);
        gas("A01",T.minusMinutes(45),40); gas("A01",T.minusMinutes(15),50); gas("A01",T,60);
        assertThat(scanner.scanLive("A01").slopePerHour()).isNull(); assertThat(rule("R3_TREND")).isEmpty();
    }
    @Test void decreasingTrendDoesNotAlert() { series(60,56,52,48,44); scanner.scanLive("A01"); assertThat(rule("R3_TREND")).isEmpty(); }
    @Test void repeatedScanDoesNotCreateOrRepushUnchangedAlert() {
        series(40,43,46,49,52); scanner.scanLive("A01");
        long count=((Number)hub.status().get("published")).longValue();
        for(int i=0;i<5;i++) scanner.scanLive("A01");
        assertThat(rule("R3_TREND")).hasSize(1);
        assertThat(((Number)hub.status().get("published")).longValue()).isEqualTo(count);
    }
    @Test void missingCountsNativeStepsWithGraceNotFiveSecondScans() {
        gas("A01",T,40);
        now(T.plusMinutes(45).plusSeconds(59)); assertThat(scanner.scanLive("A01").missingSteps()).isEqualTo(2);
        assertThat(rule("R4_DATA")).isEmpty();
        now(T.plusMinutes(46)); assertThat(scanner.scanLive("A01").missingSteps()).isEqualTo(3);
        assertThat(rule("R4_DATA")).hasSize(1); assertThat(rule("R4_DATA").getFirst().threshold()).isEqualTo(2);
    }
    @Test void constantSequenceIsOnlySuspectedStuck() {
        series(40,40,40,40); assertThat(scanner.scanLive("A01").stuckSteps()).isEqualTo(4);
        assertThat(rule("R4_DATA").getFirst().message()).contains("疑似卡死");
        assertThat(rule("R4_DATA").getFirst().threshold()).isEqualTo(4);
    }
    @Test void nonConstantSequenceDoesNotTriggerStuck() { series(40,40,40,40.01); scanner.scanLive("A01"); assertThat(rule("R4_DATA")).isEmpty(); }
    @Test void invalidTargetIsIsolatedAndBecomesDataAlert() {
        gas("A01",T,40); gas("A01",T.plusMinutes(1),300);
        assertThat(scanner.scanLive("A01").invalidTargetRows()).isEqualTo(1);
        assertThat(rule("R4_DATA").getFirst().evidence()).containsEntry("condition","INVALID_TARGET");
        assertThat(jdbc.queryForObject("SELECT rto_out_conc FROM fact_15min WHERE station_id='A01'",Double.class)).isEqualTo(40);
        assertThat(rule("R1_CURRENT")).isEmpty();
    }
    @Test void stuckAndInvalidTargetHaveIndependentDedupConditions() {
        series(40,40,40,40); gas("A01",T.plusMinutes(1),300); scanner.scanLive("A01"); scanner.scanLive("A01");
        assertThat(rule("R4_DATA")).hasSize(2);
    }
    @Test void highValidConcentrationIsCurrentRiskNotBadData() { gas("A01",T,150); scanner.scanLive("A01"); assertThat(rule("R1_CURRENT")).hasSize(1); assertThat(rule("R4_DATA")).isEmpty(); }

    @Test void futureReadingDoesNotOverrideNormalOrHighCurrentReadings() {
        gas("A01",T.plusHours(3),120);
        gas("A01",T,35);
        assertThat(scanner.scanLive("A01")).isNotNull();
        assertThat(rule("R1_CURRENT")).isEmpty();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM source_reading WHERE event_ts>?",Integer.class,T.plusMinutes(2))).isEqualTo(1);

        gas("A01",T.plusMinutes(2),105);
        assertThat(rule("R1_CURRENT")).singleElement().satisfies(alert -> {
            assertThat(alert.value()).isEqualTo(105);
            assertThat(alert.dataTs()).isEqualTo(T.plusMinutes(2));
        });
    }

    @Test void liveConcentrationKeepsActualSamplingTimesAndExcludesOtherSourcesAndWindows() throws Exception {
        String path = "/api/v1/stations/A01/live-concentration";
        var empty = data(get(path),200);
        assertThat(empty.path("points").isEmpty()).isTrue();
        assertThat(Duration.between(OffsetDateTime.parse(empty.path("from").asText()),
                OffsetDateTime.parse(empty.path("to").asText()))).isEqualTo(Duration.ofMinutes(30));

        var first = T.minusMinutes(2);
        var second = T.plusMinutes(2);
        gas("A01",first,42);
        gas("A01",second,53);
        gas("A01",T.plusMinutes(3),120);
        gas("A01",T.minusMinutes(40),55);
        gas("A02",T,61);
        ingest.ingest(new IngestRequest("A01","CSV_HISTORY",null,
                List.of(Map.of("timestamp",T.toString(),"rto_out_conc",75)),"history","GAS",null));
        ingest.ingest(new IngestRequest("A01","MANUAL",null,
                List.of(Map.of("timestamp",second.toString(),"rto_out_conc",65)),"secondary","GENERAL",null));

        var points = data(get(path),200).path("points");
        assertThat(points.size()).isEqualTo(2);
        assertThat(points.get(0).path("value").asDouble()).isEqualTo(42);
        assertThat(OffsetDateTime.parse(points.get(0).path("ts").asText()).isEqual(first)).isTrue();
        assertThat(points.get(1).path("value").asDouble()).isEqualTo(53);
        assertThat(OffsetDateTime.parse(points.get(1).path("ts").asText()).isEqual(second)).isTrue();
    }

    @Test void futureReadingInCurrentBucketIsIgnoredByIngestAndScheduledR1() {
        now(T.plusSeconds(10));
        gas("A01",T.plusSeconds(30),120);
        gas("A01",T.minusMinutes(2),35);
        assertThat(jdbc.queryForObject("SELECT rto_out_conc FROM fact_15min WHERE station_id='A01'",Double.class)).isEqualTo(120);
        scanner.scanLive("A01");
        assertThat(rule("R1_CURRENT")).isEmpty();

        // A recent file import can be inspected by a manually enabled scanner.
        String csv = "timestamp,rto_out_conc\n" + T.minusMinutes(2) + ",105\n";
        ingest.ingestFile(new MockMultipartFile("file","gas.csv","text/csv",csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "A01","gas-A01","GAS","UTF-8");
        assertThat(rule("R1_CURRENT")).isEmpty();
        scanner.scanLive("A01");
        assertThat(rule("R1_CURRENT")).singleElement().satisfies(alert -> {
            assertThat(alert.value()).isEqualTo(105);
            assertThat(alert.dataTs()).isEqualTo(T.minusMinutes(2));
        });
    }

    @Test void futureRowInSameBatchCannotSuppressCurrentAlertOrMonitoring() {
        ingest.ingest(new IngestRequest("A01","JSON_STREAM",null,List.of(
                Map.of("timestamp",T.plusHours(3).toString(),"rto_out_conc",120),
                Map.of("timestamp",T.toString(),"rto_out_conc",105)),"gas-A01","GAS",null));
        assertThat(rule("R1_CURRENT")).singleElement().satisfies(alert -> assertThat(alert.value()).isEqualTo(105));
        assertThat(scanner.scanLive("A01")).isNotNull();
    }

    @Test void existingFutureDatedAlertDoesNotBlockGenuineCurrentAlert() {
        jdbc.update("""
                INSERT INTO alert_event(alert_id,station_id,rule_code,"level","value",status,data_ts)
                VALUES ('future-r1','A01','R1_CURRENT','critical',120,'OPEN',?)
                """,T.plusHours(3));
        gas("A01",T,105);
        assertThat(rule("R1_CURRENT")).extracting(AlertView::value).containsExactlyInAnyOrder(120.0,105.0);
    }

    @Test void historicalCsvDoesNotArmLiveButExplicitDemoIsMarked() {
        OffsetDateTime h=T.minusYears(2);
        StringBuilder csv=new StringBuilder("timestamp,rto_out_conc\n");
        for(int i=0;i<5;i++) csv.append(h.minusMinutes(60-i*15L)).append(',').append(140+i*3).append('\n');
        ingest.ingestFile(new MockMultipartFile("file","gas.csv","text/csv",csv.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)),"A01","history","GAS","UTF-8");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM station_monitor",Integer.class)).isZero();
        assertThat(rule("R1_CURRENT")).isEmpty();
        assertThat(scanner.scanLive("A01")).isNull();
        var result=scanner.scanDemo("A01",h.plusMinutes(2));
        assertThat(result.mode()).isEqualTo("HISTORICAL_RULE_DEMO");
        assertThat(rule("R3_TREND").getFirst().message()).contains("历史规则演示");
    }
    @Test void oldHighJsonDoesNotClaimCurrentRiskOrArmMonitoring() {
        gas("A01",T.minusYears(2),150);
        assertThat(rule("R1_CURRENT")).isEmpty(); assertThat(scanner.scanLive("A01")).isNull();
    }
    @Test void weatherOnlyDoesNotArmMonitoringOrCreatePollutionAlert() {
        ingest.ingest(new IngestRequest("A01","JSON_STREAM",null,List.of(Map.of("timestamp",T.toString(),"ambient_temp",23)),"weather","WEATHER",null));
        assertThat(scanner.scanLive("A01")).isNull(); assertThat(alerts.list(null,20)).isEmpty();
    }
    @Test void pausedMonitorStaysPausedOnNewLiveData() {
        gas("A01",T,40); monitoring.set("A01",false); gas("A01",T.plusMinutes(1),42);
        assertThat(scanner.scanLive("A01")).isNull();
        monitoring.set("A01",true); assertThat(scanner.scanLive("A01")).isNotNull();
    }
    @Test void trendUsesExistingAckCloseAndCooldown() {
        series(40,43,46,49,52); scanner.scanLive("A01"); String id=rule("R3_TREND").getFirst().alertId();
        alerts.acknowledge(id,"tester","核查"); alerts.close(id,"tester","已检查"); scanner.scanLive("A01");
        assertThat(rule("R3_TREND")).hasSize(1); assertThat(alerts.find(id).status()).isEqualTo("CLOSED");
        assertThat(alerts.find(id).timeline()).extracting(AlertView.Action::action).containsExactly("CREATED","ACK","CLOSED");
    }
    @Test void sseOnlyDispatchesCommittedEventsAndDropsRollback() {
        long before=((Number)hub.status().get("published")).longValue();
        var tx=new TransactionTemplate(transactions);
        assertThatThrownBy(() -> tx.execute(status -> {
            events.publishEvent(new LiveEvent("alert.created","A01",Map.of("test","rollback")));
            assertThat(((Number)hub.status().get("published")).longValue()).isEqualTo(before);
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(((Number)hub.status().get("published")).longValue()).isEqualTo(before);
        tx.execute(status -> { events.publishEvent(new LiveEvent("alert.updated","A01",Map.of("test","commit"))); return null; });
        assertThat(((Number)hub.status().get("published")).longValue()).isEqualTo(before+1);
    }
    @Test void realSseEmitterFiltersStationAndCarriesLifecycle() throws Exception {
        var result=mvc.perform(get("/api/v1/stream").param("stationId","A01")).andReturn();
        assertThat(result.getRequest().isAsyncStarted()).isTrue();
        gas("A02",T,101); gas("A01",T,101);
        var own=rule("R1_CURRENT").stream().filter(a -> a.stationId().equals("A01")).findFirst().orElseThrow();
        alerts.acknowledge(own.alertId(),"tester","seen"); alerts.close(own.alertId(),"tester","done");
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
        while(!result.getResponse().getContentAsString().contains("CLOSED") && System.nanoTime()<deadline) Thread.sleep(10);
        String body=result.getResponse().getContentAsString();
        assertThat(body).contains("event:stream.ready","event:alert.created","event:alert.updated","CLOSED","event:sensor.reading","event:data.quality");
        assertThat(body).doesNotContain("\"stationId\":\"A02\""); hub.close();
    }
    @Test void monitoringApisValidateInputAndPublishHonestStatus() throws Exception {
        var status=data(get("/api/v1/monitoring/status"),200);
        assertThat(status.path("scannerEnabled").asBoolean()).isFalse(); assertThat(status.path("intervalMs").asInt()).isEqualTo(5000);
        data(post("/api/v1/stations/A01/monitoring").contentType("application/json").content("{}"),400);
        data(post("/api/v1/stations/A01/demo/alert-scan").contentType("application/json").content("{}"),400);
        data(post("/api/v1/stations/NO/monitoring").contentType("application/json").content("{\"enabled\":true}"),404);
        data(get("/api/v1/stream").param("stationId","NO"),404);
        data(get("/missing-demo-resource"),404);
    }
    @Test void cachedReplayIsCheckedWithoutCallingPythonAndRetainsDemoSemantics() {
        gas("A01",T,40);
        jdbc.update("""
                INSERT INTO forecast_run(station_id,issued_at,model_version,step_minutes,points_json,summary_json,semantics_json)
                VALUES ('A01',?,'history-replay-v1',15,'[]','{"peakP50":95}',
                '{"mode":"HISTORY_REPLAY","isDemo":true,"trained":false,"backtest":{"status":"NOT_RUN"}}')
                """,T);
        scanner.scanLive("A01");scanner.scanLive("A01");
        assertThat(rule("R2_FORECAST")).hasSize(1);
        assertThat(rule("R2_FORECAST").getFirst().message()).contains("非模型预警");
        assertThat(rule("R2_FORECAST").getFirst().curveMode()).isEqualTo("HISTORY_REPLAY");
        assertThat(rule("R2_FORECAST").getFirst().evidence()).containsKey("semantics");
    }
    @Test void oldOrUnmarkedCachedCurveIsNotReinterpretedAsCurrentRisk() {
        gas("A01",T,40);
        jdbc.update("""
                INSERT INTO forecast_run(station_id,issued_at,model_version,step_minutes,points_json,summary_json,semantics_json)
                VALUES ('A01',?,'unknown',15,'[]','{"peakP50":195}',NULL)
                """,T);
        scanner.scanLive("A01"); assertThat(rule("R2_FORECAST")).isEmpty();
    }

    @Test void legacyCurveAlertUsesHistoricalWordingInListAndOverview() throws Exception {
        String oldMessage = "未来 6 小时预测峰值 106.0 mg/m³，超过阈值 80";
        jdbc.update("""
                INSERT INTO alert_event(alert_id,station_id,rule_code,"level","value","threshold","message",status,evidence_json)
                VALUES ('legacy-r2','A01','R2_FORECAST','critical',106,80,?,'OPEN',
                '{"modelVersion":"persistence-b1","exceedanceProbability":0.95}')
                """,oldMessage);
        for (var alert : List.of(data(get("/api/v1/alerts"),200).get(0),
                data(get("/api/v1/park/overview"),200).path("alerts").get(0))) {
            assertThat(alert.path("curveMode").asText()).isEqualTo("LEGACY_CURVE");
            assertThat(alert.path("message").asText()).contains("旧版曲线告警","106.0","历史追溯").doesNotContain("预测");
            assertThat(alert.path("evidence").path("modelVersion").asText()).isEqualTo("persistence-b1");
        }
        assertThat(jdbc.queryForObject("SELECT \"message\" FROM alert_event WHERE alert_id='legacy-r2'",String.class))
                .isEqualTo(oldMessage);
        jdbc.update("UPDATE alert_event SET evidence_json='null' WHERE alert_id='legacy-r2'");
        assertThat(data(get("/api/v1/alerts"),200).get(0).path("curveMode").asText()).isEqualTo("LEGACY_CURVE");
    }
    @Test void oneStationFailureDoesNotStopOtherStations() {
        monitoring.set("A01",true); monitoring.set("A02",true);
        AlertScanner broken=org.mockito.Mockito.mock(AlertScanner.class);
        org.mockito.Mockito.doThrow(new IllegalStateException("synthetic station failure")).when(broken).scanLive("A01");
        new BackgroundScanner(jdbc,broken).scan();
        org.mockito.Mockito.verify(broken).scanLive("A02");
        assertThat(jdbc.queryForObject("SELECT last_error FROM station_monitor WHERE station_id='A01'",String.class)).contains("synthetic station failure");
    }
}
