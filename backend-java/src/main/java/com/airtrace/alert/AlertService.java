package com.airtrace.alert;

import com.airtrace.common.ApiException;
import com.airtrace.config.AppProperties;
import com.airtrace.forecast.ForecastView;
import com.airtrace.station.StationService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.context.ApplicationEventPublisher;
import com.airtrace.stream.LiveEvent;
import java.time.Clock;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AlertService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final double threshold;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final StationService stations;

    public AlertService(JdbcTemplate jdbc, ObjectMapper mapper, AppProperties properties,
                        ApplicationEventPublisher events, Clock clock, StationService stations) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.threshold = properties.forecast().threshold();
        this.events=events; this.clock=clock; this.stations=stations;
    }

    @Transactional
    public void raiseForecastAlert(ForecastView forecast) {
        double peak = forecast.summary().peakP50();
        if (peak < threshold) return;
        String curveName = "HISTORY_REPLAY".equals(forecast.semantics().mode())
                ? "历史回放片段" : "演示占位曲线";
        upsert(forecast.stationId(), "R2_FORECAST", "DEFAULT", threshold, peak >= 90 ? "critical" : "warning",
                forecast.issuedAt(), peak,
                "%s峰值 %.1f mg/m³，达到演示阈值 %.0f（非模型预警）".formatted(curveName, peak, threshold),
                Map.of("peakP50", peak, "threshold", threshold,
                        "issuedAt", forecast.issuedAt().toString(), "modelVersion", forecast.modelVersion(),
                        "degraded", forecast.degraded(), "semantics", forecast.semantics(), "points", forecast.points()));
    }

    @Transactional
    public void checkCurrentAlert(String stationId, OffsetDateTime asOf) {
        var target = stations.observedTarget(stationId, asOf.minusMinutes(30), asOf);
        if (target != null) raiseCurrentAlert(stationId, target.value(), target.time());
    }

    @Transactional
    public void raiseCurrentAlert(String stationId, Double current, OffsetDateTime dataTs) {
        if (current == null || dataTs == null || current < threshold) return;
        upsert(stationId, "R1_CURRENT", "DEFAULT", threshold, current >= 100 ? "critical" : "warning", dataTs, current,
                "当前浓度 %.1f mg/m³，达到演示阈值 %.0f".formatted(current, threshold),
                Map.of("currentVocs", current, "threshold", threshold, "dataTs", dataTs.toString(),
                        "note", "Current measurement/replay alert, not evidence of advance prediction."));
    }

    @Transactional
    public void raiseRule(String station,String rule,String condition,double ruleThreshold,String level,
                          OffsetDateTime dataTs,double value,String message,Map<String,Object> evidence) {
        upsert(station,rule,condition,ruleThreshold,level,dataTs,value,message,evidence);
    }

    private void notifyChange(String name,String id) {
        AlertView view=find(id);
        events.publishEvent(new LiveEvent(name,view.stationId(),view));
    }

    private int severity(String level) {
        return switch(level) { case "critical" -> 3; case "warning" -> 2; case "attention" -> 1; default -> 0; };
    }

    private void upsert(String station, String rule, String condition, double ruleThreshold, String level, OffsetDateTime dataTs,
                                     double value, String message, Map<String, Object> evidence) {
        // Same station lock as ingestion/scanning; held until commit, including concurrent HTTP calls.
        jdbc.queryForObject("SELECT station_id FROM station WHERE station_id=? FOR UPDATE",String.class,station);
        String json;
        try {
            json = mapper.writeValueAsString(evidence);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot preserve alert evidence", ex);
        }
        OffsetDateTime now = OffsetDateTime.now(clock);
        List<Map<String, Object>> active = jdbc.queryForList("""
                SELECT alert_id, "level", "value", data_ts FROM alert_event
                WHERE station_id=? AND rule_code=? AND condition_key=? AND status IN ('OPEN','ACK')
                AND (rule_code<>'R1_CURRENT' OR data_ts IS NULL OR data_ts<=?)
                ORDER BY created_at DESC LIMIT 1
                """, station, rule, condition, now);
        if (!active.isEmpty()) {
            var old = active.getFirst();
            String id = (String) old.get("alert_id");
            OffsetDateTime oldTs = (OffsetDateTime) old.get("data_ts");
            if (oldTs != null && dataTs.isBefore(oldTs)) return;
            boolean upgrade = severity(level)>severity(old.get("level").toString());
            double oldValue = ((Number) old.get("value")).doubleValue();
            if (upgrade || value > oldValue) {
                jdbc.update("""
                        UPDATE alert_event SET "level"=?, "value"=?, "threshold"=?, "message"=?, data_ts=?, evidence_json=?
                        WHERE alert_id=?
                        """, severity(level)<severity(old.get("level").toString())?old.get("level"):level,
                        value, ruleThreshold, message, dataTs, json, id);
            }
            if (upgrade) {
                jdbc.update("UPDATE alert_event SET status='OPEN',ack_at=NULL,ack_operator=NULL,ack_note=NULL WHERE alert_id=?", id);
                action(id, "UPGRADED", "system", "风险升级为"+level+"，需重新确认");
            }
            if(upgrade || value>oldValue) notifyChange("alert.updated",id);
            return;
        }
        Integer cooldown = jdbc.queryForObject("""
                SELECT COUNT(*) FROM alert_event WHERE station_id=? AND rule_code=? AND condition_key=?
                  AND status='CLOSED' AND close_at>=? AND ("level"='critical' OR ?<>'critical')
                  AND (rule_code<>'R1_CURRENT' OR data_ts IS NULL OR data_ts<=?)
                """, Integer.class, station, rule, condition, now.minusMinutes(30), level, now);
        if (cooldown != null && cooldown > 0) return;
        String id = "ALT-" + station + "-" + UUID.randomUUID().toString().substring(0, 12);
        jdbc.update("""
                INSERT INTO alert_event(alert_id,station_id,rule_code,condition_key,"level",data_ts,"value","threshold","message",status,evidence_json,created_at)
                VALUES (?,?,?,?,?,?,?,?,?,'OPEN',?,?)
                """, id, station, rule, condition, level, dataTs, value, ruleThreshold, message, json,now);
        action(id, "CREATED", "system", "规则命中；建议核查运行状态并通知值班人员");
        notifyChange("alert.created",id);
    }

    public List<AlertView> list(String status, int limit) {
        String normalized = status == null || status.isBlank() ? null : status.toUpperCase(java.util.Locale.ROOT);
        if (normalized != null && !Set.of("OPEN", "ACK", "CLOSED").contains(normalized)) {
            throw new ApiException(40001, HttpStatus.BAD_REQUEST, "status must be OPEN, ACK or CLOSED");
        }
        int size = Math.min(Math.max(limit, 1), 200);
        if (normalized == null) {
            return jdbc.query("SELECT * FROM alert_event ORDER BY created_at DESC LIMIT ?", this::mapRow, size);
        }
        return jdbc.query("SELECT * FROM alert_event WHERE status=? ORDER BY created_at DESC LIMIT ?", this::mapRow, normalized, size);
    }

    public AlertView find(String id) {
        return jdbc.query("SELECT * FROM alert_event WHERE alert_id=?", this::mapRow, id).stream()
                .findFirst().orElseThrow(() -> new ApiException(40402, HttpStatus.NOT_FOUND, "alert not found: " + id));
    }

    @Transactional
    public AlertView acknowledge(String id, String operator, String note) {
        AlertView old = find(id);
        if ("CLOSED".equals(old.status())) throw transition("closed alert cannot be acknowledged");
        int updated = jdbc.update("""
                UPDATE alert_event SET status='ACK',ack_at=?,ack_operator=?,ack_note=?
                WHERE alert_id=? AND status='OPEN'
                """, OffsetDateTime.now(clock),operator, note, id);
        if (updated > 0) { action(id, "ACK", operator, note); notifyChange("alert.updated",id); }
        return find(id);
    }

    @Transactional
    public AlertView close(String id, String operator, String reason) {
        AlertView old = find(id);
        if ("OPEN".equals(old.status())) throw transition("acknowledge alert before closing");
        int updated = jdbc.update("""
                UPDATE alert_event SET status='CLOSED',close_at=?,close_operator=?,close_reason=?
                WHERE alert_id=? AND status='ACK'
                """, OffsetDateTime.now(clock),operator, reason, id);
        if (updated > 0) { action(id, "CLOSED", operator, reason); notifyChange("alert.updated",id); }
        return find(id);
    }

    private ApiException transition(String message) {
        return new ApiException(40902, HttpStatus.CONFLICT, message);
    }

    private void action(String id, String action, String operator, String note) {
        jdbc.update("INSERT INTO alert_action(alert_id,action,operator_name,note,created_at) VALUES (?,?,?,?,?)", id, action, operator, note,OffsetDateTime.now(clock));
    }

    public int countOpen() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM alert_event WHERE status='OPEN'", Integer.class);
    }

    public int countOpenCritical() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM alert_event WHERE status='OPEN' AND \"level\"='critical'", Integer.class);
    }

    private AlertView mapRow(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        Map<String, Object> evidence = Map.of();
        if (rs.getString("evidence_json") != null) {
            try {
                Map<String, Object> stored = mapper.readValue(rs.getString("evidence_json"), new TypeReference<>() { });
                if (stored != null) evidence = stored;
            } catch (Exception ignored) {
                evidence = Map.of("note", "legacy evidence could not be parsed");
            }
        }
        String id = rs.getString("alert_id");
        String rule = rs.getString("rule_code");
        String curveMode = "R2_FORECAST".equals(rule) ? curveMode(evidence) : null;
        Double value = rs.getObject("value", Double.class);
        Double recordedThreshold = rs.getObject("threshold", Double.class);
        String message = rs.getString("message");
        if ("LEGACY_CURVE".equals(curveMode)) {
            message = value != null && recordedThreshold != null
                    ? "旧版曲线告警，记录峰值 %.1f mg/m³，记录阈值 %.1f mg/m³（仅供历史追溯）"
                        .formatted(value, recordedThreshold)
                    : "旧版曲线告警，仅供历史追溯。";
        }
        List<AlertView.Action> timeline = jdbc.query("SELECT * FROM alert_action WHERE alert_id=? ORDER BY id",
                (r, i) -> new AlertView.Action(r.getString("action"), r.getString("operator_name"),
                        r.getString("note"), r.getObject("created_at", OffsetDateTime.class)), id);
        return new AlertView(id, rs.getString("station_id"), rule, curveMode, rs.getString("level"),
                rs.getObject("data_ts", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class),
                value, recordedThreshold, message, rs.getString("status"),
                rs.getObject("ack_at", OffsetDateTime.class), rs.getString("ack_operator"), rs.getString("ack_note"),
                rs.getObject("close_at", OffsetDateTime.class), rs.getString("close_operator"), rs.getString("close_reason"),
                evidence, timeline);
    }

    private String curveMode(Map<String, Object> evidence) {
        if (evidence.get("semantics") instanceof Map<?, ?> semantics
                && Boolean.TRUE.equals(semantics.get("isDemo"))
                && Boolean.FALSE.equals(semantics.get("trained"))) {
            Object mode = semantics.get("mode");
            if ("HISTORY_REPLAY".equals(mode) || "LAST_VALUE_DEMO".equals(mode)) return (String) mode;
        }
        return "LEGACY_CURVE";
    }
}
