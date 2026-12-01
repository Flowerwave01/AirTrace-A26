package com.airtrace.forecast;

import com.airtrace.alert.AlertService;
import com.airtrace.common.ApiException;
import com.airtrace.config.AppProperties;
import com.airtrace.fact.SeriesService;
import com.airtrace.station.StationService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.Duration;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import com.airtrace.stream.LiveEvent;

@Service
public class ForecastService {

    private static final Logger log = LoggerFactory.getLogger(ForecastService.class);
    private static final int HISTORY_LIMIT = 96;

    private final SeriesService seriesService;
    private final StationService stationService;
    private final PythonForecastClient pythonClient;
    private final AlertService alertService;
    private final AppProperties properties;
    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final ApplicationEventPublisher events;

    public ForecastService(
            SeriesService seriesService,
            StationService stationService,
            PythonForecastClient pythonClient,
            AlertService alertService,
            AppProperties properties,
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            Clock clock,
            ApplicationEventPublisher events
    ) {
        this.seriesService = seriesService;
        this.stationService = stationService;
        this.pythonClient = pythonClient;
        this.alertService = alertService;
        this.properties = properties;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.events = events;
    }

    public ForecastView forecast(String stationId, OffsetDateTime requestedIssuedAt) {
        long started = System.nanoTime();
        if (!stationService.exists(stationId)) {
            throw new ApiException(40401, HttpStatus.NOT_FOUND, "station not found: " + stationId);
        }
        List<Map<String, Object>> history = seriesService.loadWindow(stationId, HISTORY_LIMIT);
        if (history.isEmpty()) {
            throw new ApiException(42201, HttpStatus.UNPROCESSABLE_ENTITY,
                    "no data for station " + stationId + ", ingest at least one 15-min reading first");
        }

        OffsetDateTime issuedAt = (OffsetDateTime) history.getLast().get("timestamp");
        if (requestedIssuedAt != null && !requestedIssuedAt.isEqual(issuedAt)) {
            throw new ApiException(40001, HttpStatus.BAD_REQUEST,
                    "B1 supports only the latest observation as issuedAt; historical backtest is not implemented");
        }
        OffsetDateTime previous = null;
        for (Map<String, Object> row : history) {
            if (!(row.get("rto_out_conc") instanceof Number target) || !Double.isFinite(target.doubleValue())) {
                throw new ApiException(42201,HttpStatus.UNPROCESSABLE_ENTITY,
                        "target history is incomplete; use explicit demo/history-replay instead of fabricating missing concentration");
            }
            OffsetDateTime ts = (OffsetDateTime) row.get("timestamp");
            if (!ts.isEqual(com.airtrace.fact.FactTime.bucket(ts)) ||
                    (previous != null && !Duration.between(previous, ts).equals(Duration.ofMinutes(15)))) {
                throw new ApiException(42201, HttpStatus.UNPROCESSABLE_ENTITY,
                        "history must contain consecutive 15-minute observations; gaps are not silently filled");
            }
            previous = ts;
        }

        String requestId = "req-" + UUID.randomUUID().toString().substring(0, 8);
        ForecastRequest request = new ForecastRequest(
                requestId,
                stationId,
                issuedAt,
                history,
                Map.of()
        );

        ForecastView view;
        try {
            PythonForecastResponse response = pythonClient.forecast(request);
            validateResponse(stationId, issuedAt, response);
            view = toView(stationId, issuedAt, response, elapsedMs(started));
        } catch (Exception ex) {
            String reason = ex instanceof org.springframework.web.client.RestClientResponseException responseError
                    ? "HTTP " + responseError.getStatusCode().value() : ex.getClass().getSimpleName();
            log.warn("Curve service failed, using last-value demo placeholder: {}", reason);
            view = fallback(stationId, issuedAt, history, elapsedMs(started));
        }

        persist(view);
        alertService.raiseForecastAlert(view);
        return new ForecastView(view.stationId(), view.issuedAt(), view.modelVersion(), view.featureSchemaVersion(),
                view.horizon(), view.stepMinutes(), view.degraded(), view.points(), view.summary(), view.drivers(),
                elapsedMs(started), view.semantics());
    }

    private int elapsedMs(long started) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(1, (System.nanoTime() - started) / 1_000_000));
    }

    public ForecastView historyReplay(String stationId, String scenario) {
        if (!stationService.exists(stationId)) {
            throw new ApiException(40401, HttpStatus.NOT_FOUND, "station not found: " + stationId);
        }
        if (!List.of("normal", "exceedance").contains(scenario)) {
            throw new ApiException(40001, HttpStatus.BAD_REQUEST, "scenario must be normal or exceedance");
        }
        long started = System.nanoTime();
        OffsetDateTime issuedAt = stationService.latestTs(stationId);
        OffsetDateTime now = OffsetDateTime.now(clock);
        if (issuedAt == null || issuedAt.isBefore(now.minusMinutes(30)) || issuedAt.isAfter(now)) {
            issuedAt = com.airtrace.fact.FactTime.bucket(now);
        }
        ForecastView view;
        try {
            PythonForecastResponse response = pythonClient.historyReplay(stationId, issuedAt, scenario);
            validateResponse(stationId, issuedAt, response);
            if (response.semantics() == null || !"HISTORY_REPLAY".equals(response.semantics().mode())
                    || response.semantics().replaySource() == null
                    || !scenario.equals(response.semantics().replaySource().get("scenario"))) {
                throw new IllegalStateException("missing replay provenance");
            }
            view = toView(stationId, issuedAt, response, elapsedMs(started));
        } catch (Exception ex) {
            throw new ApiException(50301, HttpStatus.SERVICE_UNAVAILABLE,
                    "历史回放数据服务暂不可用；本接口不使用模型，也不静默生成替代历史片段");
        }
        persist(view);
        alertService.raiseForecastAlert(view);
        return new ForecastView(view.stationId(), view.issuedAt(), view.modelVersion(), view.featureSchemaVersion(),
                view.horizon(), view.stepMinutes(), view.degraded(), view.points(), view.summary(), view.drivers(),
                elapsedMs(started), view.semantics());
    }

    private void validateResponse(String stationId, OffsetDateTime issuedAt, PythonForecastResponse response) {
        if (response == null || !stationId.equals(response.stationId()) || response.points() == null ||
                response.points().size() != properties.forecast().horizonSteps() ||
                response.stepMinutes() != properties.forecast().stepMinutes()) {
            throw new IllegalStateException("invalid forecast shape or station");
        }
        for (int i = 0; i < response.points().size(); i++) {
            ForecastPoint p = response.points().get(i);
            if (p == null || p.ts() == null ||
                    !p.ts().isEqual(issuedAt.plusMinutes((long) (i + 1) * properties.forecast().stepMinutes())) ||
                    !Double.isFinite(p.p10()) || !Double.isFinite(p.p50()) || !Double.isFinite(p.p90()) ||
                    p.p10() < 0 || p.p10() > p.p50() || p.p50() > p.p90()) {
                throw new IllegalStateException("invalid forecast time, value or interval order");
            }
        }
        if (response.semantics() != null && "HISTORY_REPLAY".equals(response.semantics().mode())) {
            if (response.semantics().trained() || !response.semantics().isDemo()
                    || response.semantics().replaySource() == null || response.semantics().backtest() == null
                    || !"NOT_RUN".equals(response.semantics().backtest().status())
                    || response.exceedanceProbability() != null
                    || response.points().stream().anyMatch(p -> p.p10() != p.p50() || p.p50() != p.p90())) {
                throw new IllegalStateException("historical replay must be explicitly marked and must not invent uncertainty");
            }
        }
    }

    private ForecastView toView(String stationId, OffsetDateTime issuedAt, PythonForecastResponse response, int latencyMs) {
        // TODO(MODEL-INTEGRATION): preserve real model semantics only after implementation and verification.
        // For the current demo no probabilities, learned quantiles or backtest scores are manufactured.
        ForecastSummary summary = summarize(response.points(), properties.forecast().threshold());
        return new ForecastView(
                stationId,
                issuedAt,
                response.modelVersion() == null ? "python-forecast" : response.modelVersion(),
                response.featureSchemaVersion() == null ? "fs-b1" : response.featureSchemaVersion(),
                "6h",
                response.stepMinutes() <= 0 ? properties.forecast().stepMinutes() : response.stepMinutes(),
                response.degraded(),
                response.points(),
                summary,
                List.of(),
                latencyMs,
                response.semantics() == null ? ForecastSemantics.baseline() : response.semantics()
        );
    }

    private ForecastView fallback(
            String stationId,
            OffsetDateTime issuedAt,
            List<Map<String, Object>> history,
            int latencyMs
    ) {
        double last = lastTarget(history);
        List<ForecastPoint> points = new ArrayList<>();
        for (int i = 1; i <= properties.forecast().horizonSteps(); i++) {
            double p50 = Math.max(0, last);
            points.add(new ForecastPoint(
                    issuedAt.plusMinutes((long) properties.forecast().stepMinutes() * i),
                    p50,
                    p50,
                    p50
            ));
        }
        ForecastSummary summary = summarize(points, properties.forecast().threshold());
        return new ForecastView(
                stationId,
                issuedAt,
                "fallback-last-value-demo",
                "fs-b1",
                "6h",
                properties.forecast().stepMinutes(),
                true,
                points,
                summary,
                List.of(),
                latencyMs,
                ForecastSemantics.baseline()
        );
    }

    private ForecastSummary summarize(List<ForecastPoint> points, double threshold) {
        ForecastPoint peak = points.stream()
                .max((a, b) -> Double.compare(a.p50(), b.p50()))
                .orElseThrow();
        return new ForecastSummary(peak.p50(), peak.ts(), null, threshold);
    }

    private double lastTarget(List<Map<String, Object>> history) {
        for (int i = history.size() - 1; i >= 0; i--) {
            Object value = history.get(i).get("rto_out_conc");
            if (value instanceof Number number) {
                return number.doubleValue();
            }
        }
        return 30.0;
    }

    private void persist(ForecastView view) {
        try {
            String pointsJson = objectMapper.writeValueAsString(view.points());
            String summaryJson = objectMapper.writeValueAsString(view.summary());
            String semanticsJson = objectMapper.writeValueAsString(view.semantics());
            jdbc.update("""
                            INSERT INTO forecast_run
                                (station_id, issued_at, model_version, feature_schema_version,
                                 step_minutes, points_json, summary_json, degraded, semantics_json)
                            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                            """,
                    view.stationId(),
                    view.issuedAt(),
                    view.modelVersion(),
                    view.featureSchemaVersion(),
                    view.stepMinutes(),
                    pointsJson,
                    summaryJson,
                    view.degraded(),
                    semanticsJson
            );
            events.publishEvent(new LiveEvent("forecast.updated",view.stationId(),view));
        } catch (JsonProcessingException ex) {
            log.warn("Failed to serialize forecast run: {}", ex.getMessage());
        } catch (Exception ex) {
            log.warn("Failed to persist forecast run: {}", ex.getMessage());
        }
    }
}
