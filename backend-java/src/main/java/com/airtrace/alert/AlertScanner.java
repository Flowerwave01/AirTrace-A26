package com.airtrace.alert;

import com.airtrace.common.ApiException;
import com.airtrace.config.AppProperties;
import com.airtrace.fact.FactTime;
import com.airtrace.station.StationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
public class AlertScanner {
    private final JdbcTemplate jdbc;
    private final StationService stations;
    private final AlertService alerts;
    private final AlertSettings settings;
    private final AppProperties properties;
    private final Clock clock;
    private final ObjectMapper mapper;
    public AlertScanner(JdbcTemplate jdbc,StationService stations,AlertService alerts,AlertSettings settings,
                        AppProperties properties,Clock clock,ObjectMapper mapper) {
        this.jdbc=jdbc; this.stations=stations; this.alerts=alerts; this.settings=settings;
        this.properties=properties; this.clock=clock; this.mapper=mapper;
    }
    public record ScanResult(String stationId,String mode,OffsetDateTime asOf,int concentrationPoints,
                             Double slopePerHour,int missingSteps,int stuckSteps,int invalidTargetRows) { }
    private record Point(OffsetDateTime time,Double value) { }

    @Transactional
    public ScanResult scanLive(String station) {
        lock(station);
        var monitor=jdbc.queryForList("SELECT started_at FROM station_monitor WHERE station_id=? AND enabled=TRUE",station);
        if(monitor.isEmpty()) return null;
        OffsetDateTime now=OffsetDateTime.now(clock);
        ScanResult result=evaluate(station,now,(OffsetDateTime)monitor.getFirst().get("started_at"),false);
        jdbc.update("UPDATE station_monitor SET last_scan_at=?,last_error=NULL,scan_count=scan_count+1 WHERE station_id=?",now,station);
        return result;
    }
    @Transactional
    public ScanResult scanDemo(String station,OffsetDateTime asOf) {
        lock(station);
        // Explicit clock supplied by the operator, never stored as the live monitoring clock.
        return evaluate(station,asOf,asOf.minusHours(2),true);
    }
    private void lock(String station) {
        if(!stations.exists(station)) throw new ApiException(40401,HttpStatus.NOT_FOUND,"station not found");
        jdbc.queryForObject("SELECT station_id FROM station WHERE station_id=? FOR UPDATE",String.class,station);
    }
    private ScanResult evaluate(String station,OffsetDateTime asOf,OffsetDateTime started,boolean demo) {
        String mode=demo?"HISTORICAL_RULE_DEMO":"LIVE_RULE_SCAN";
        List<Point> points=jdbc.query("""
                SELECT ts_utc,rto_out_conc FROM fact_15min WHERE station_id=? AND ts_utc BETWEEN ? AND ?
                AND rto_out_conc IS NOT NULL ORDER BY ts_utc
                """,(rs,n) -> new Point(rs.getObject(1,OffsetDateTime.class),rs.getDouble(2)),station,asOf.minusHours(2),asOf);
        List<Point> lastFive=tail(points,5);
        Double slope=null;
        if(consecutive(lastFive,5) && !lastFive.getLast().time().isBefore(asOf.minusMinutes(30))) {
            double mean=lastFive.stream().mapToDouble(Point::value).average().orElseThrow();
            double covariance=0,variance=0;
            for(int i=0;i<5;i++) { double x=i*0.25-0.5; covariance+=x*(lastFive.get(i).value()-mean); variance+=x*x; }
            slope=covariance/variance;
            if(slope>=settings.trendThreshold()) {
                Map<String,Object> evidence=evidence(mode,asOf,"FAST_RISE");
                evidence.put("method","OLS_5_CONSECUTIVE_15MIN_POINTS"); evidence.put("unit","mg/m3/h");
                evidence.put("windowFrom",lastFive.getFirst().time()); evidence.put("windowTo",lastFive.getLast().time());
                evidence.put("points",lastFive); evidence.put("slopePerHour",slope);
                alerts.raiseRule(station,"R3_TREND","DEFAULT",settings.trendThreshold(),"attention",
                        lastFive.getLast().time(),slope,label(demo)+"最近1小时浓度快速上升，斜率 %.2f mg/m³/h".formatted(slope),evidence);
            }
        }
        // A native reference is considered due only after its 60-second alignment grace.
        OffsetDateTime due=FactTime.bucket(asOf.minusSeconds(60));
        OffsetDateTime firstDue=FactTime.bucket(started);
        if(firstDue.isBefore(started)) firstDue=firstDue.plusMinutes(15);
        Set<Instant> valid=new HashSet<>(); points.forEach(p -> valid.add(p.time().toInstant()));
        int missing=0;
        for(OffsetDateTime t=due;!t.isBefore(firstDue) && missing<8;t=t.minusMinutes(15)) {
            if(valid.contains(t.toInstant())) break; missing++;
        }
        if(missing>settings.missingSteps()) {
            Map<String,Object> evidence=evidence(mode,asOf,"MISSING");
            evidence.put("missingSteps",missing); evidence.put("nativeStepMinutes",15); evidence.put("lastDueAt",due);
            evidence.put("alignmentGraceSeconds",60); evidence.put("countCappedAt",8);
            alerts.raiseRule(station,"R4_DATA","MISSING",settings.missingSteps(),"info",due,missing,
                    label(demo)+"连续缺少%d个应到的15分钟有效浓度点，请检查上报和时间对齐".formatted(missing),evidence);
        }
        List<Point> stuckWindow=tail(points,settings.stuckSteps());
        int stuck=0;
        if(consecutive(stuckWindow,settings.stuckSteps()) && !stuckWindow.getLast().time().isBefore(asOf.minusMinutes(30))) {
            double min=stuckWindow.stream().mapToDouble(Point::value).min().orElseThrow();
            double max=stuckWindow.stream().mapToDouble(Point::value).max().orElseThrow();
            if(max-min<=settings.stuckTolerance()) {
                stuck=stuckWindow.size(); Map<String,Object> evidence=evidence(mode,asOf,"STUCK");
                evidence.put("points",stuckWindow); evidence.put("tolerance",settings.stuckTolerance());
                evidence.put("note","相同值仅提示疑似卡死，也可能是设备稳定运行，需人工核查");
                alerts.raiseRule(station,"R4_DATA","STUCK",settings.stuckSteps(),"info",stuckWindow.getLast().time(),stuck,
                        label(demo)+"连续%d个15分钟浓度点几乎相同，疑似卡死，请人工核查".formatted(stuck),evidence);
            }
        }
        List<Map<String,Object>> invalid=jdbc.query("""
                SELECT id,event_ts,issues_json,batch_id,row_index FROM source_reading WHERE station_id=?
                AND event_ts BETWEEN ? AND ? AND (?=TRUE OR source_type IN ('JSON_STREAM','MANUAL')) ORDER BY id
                """,(rs,n) -> {
            List<String> reasons=new ArrayList<>();
            for(JsonNode issue:parse(rs.getString(3))) if("rto_out_conc".equals(issue.path("field").asText())
                    && Set.of("INVALID_FIELD","FIELD_CONFLICT").contains(issue.path("type").asText())) reasons.add(issue.path("reason").asText());
            return reasons.isEmpty()?null:Map.of("sourceReadingId",rs.getLong(1),"eventTs",rs.getObject(2),
                    "batchId",rs.getString(4),"rowIndex",rs.getInt(5),"reasons",reasons);
        },station,asOf.minusMinutes(30),asOf,demo).stream().filter(Objects::nonNull).toList();
        if(!invalid.isEmpty()) {
            Map<String,Object> evidence=evidence(mode,asOf,"INVALID_TARGET");
            evidence.put("rows",invalid.stream().limit(20).toList()); evidence.put("rowCount",invalid.size());
            evidence.put("note","基于接入清洗的目标浓度范围/数值/单位/别名冲突问题，不是统计模型离群检测");
            alerts.raiseRule(station,"R4_DATA","INVALID_TARGET",1,"info",
                    (OffsetDateTime)invalid.getLast().get("eventTs"),invalid.size(),
                    label(demo)+"最近30分钟存在%d条无效/离群浓度输入，已隔离坏字段，请核查来源".formatted(invalid.size()),evidence);
        }
        if(!demo) {
            alerts.checkCurrentAlert(station,asOf);
            cachedCurve(station,asOf);
        }
        return new ScanResult(station,mode,asOf,points.size(),slope,missing,stuck,invalid.size());
    }
    private void cachedCurve(String station,OffsetDateTime asOf) {
        var runs=jdbc.queryForList("""
                SELECT issued_at,model_version,summary_json,semantics_json FROM forecast_run
                WHERE station_id=? AND issued_at BETWEEN ? AND ? ORDER BY issued_at DESC,id DESC LIMIT 1
                """,station,asOf.minusMinutes(30),asOf);
        if(runs.isEmpty()) return;
        var run=runs.getFirst();
        JsonNode semantics=parse(clob(run.get("semantics_json")));
        if(!Set.of("HISTORY_REPLAY","LAST_VALUE_DEMO").contains(semantics.path("mode").asText())) return;
        double peak=parse(clob(run.get("summary_json"))).path("peakP50").asDouble(Double.NaN);
        double threshold=properties.forecast().threshold();
        if(!Double.isFinite(peak) || peak<threshold) return;
        Map<String,Object> evidence=evidence("LIVE_RULE_SCAN",asOf,"CACHED_DEMO_CURVE");
        evidence.put("semantics",semantics); evidence.put("modelVersion",run.get("model_version"));
        evidence.put("peakP50",peak); evidence.put("threshold",threshold);
        alerts.raiseRule(station,"R2_FORECAST","DEFAULT",threshold,peak>=90?"critical":"warning",
                (OffsetDateTime)run.get("issued_at"),peak,"缓存演示曲线达到阈值（历史回放/占位，非模型预警）",evidence);
    }
    private String clob(Object value) {
        try { return value instanceof java.sql.Clob c?c.getSubString(1,(int)c.length()):Objects.toString(value,"null"); }
        catch(java.sql.SQLException ex) { throw new IllegalStateException(ex); }
    }
    private JsonNode parse(String json) {
        try { return mapper.readTree(json); } catch(Exception ex) { throw new IllegalStateException("invalid stored alert input",ex); }
    }
    private String label(boolean demo) { return demo?"[历史规则演示] ":""; }
    private Map<String,Object> evidence(String mode,OffsetDateTime at,String condition) {
        Map<String,Object> out=new LinkedHashMap<>(); out.put("evaluationMode",mode); out.put("evaluatedAt",at);
        out.put("condition",condition); out.put("isDemo",true); out.put("trained",false);
        out.put("note","规则检测；不证明模型预测效果，阈值为demo设定"); return out;
    }
    private List<Point> tail(List<Point> points,int n) { return points.subList(Math.max(0,points.size()-n),points.size()); }
    private boolean consecutive(List<Point> points,int n) {
        if(n<2 || points.size()!=n) return false;
        for(int i=1;i<n;i++) if(!Duration.between(points.get(i-1).time(),points.get(i).time()).equals(Duration.ofMinutes(15))) return false;
        return true;
    }
}
