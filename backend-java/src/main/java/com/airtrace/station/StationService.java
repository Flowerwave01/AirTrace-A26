package com.airtrace.station;

import com.airtrace.common.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

@Service
public class StationService {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ObjectMapper mapper;
    public StationService(JdbcTemplate jdbc,Clock clock,ObjectMapper mapper) {
        this.jdbc=jdbc; this.clock=clock; this.mapper=mapper;
    }
    public List<StationView> list() {
        return jdbc.query("SELECT station_id,name FROM station ORDER BY station_id",(rs,n) -> {
            String id=rs.getString(1); OffsetDateTime ts=latestObservationTs(id);
            long age=ts==null?Long.MAX_VALUE:Duration.between(ts,OffsetDateTime.now(clock)).getSeconds();
            String status=ts==null || age>1800?"OFFLINE":age<0?"DEGRADED":"ONLINE";
            return new StationView(id,rs.getString(2),status,latestTarget(id),ts);
        });
    }
    public boolean exists(String id) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM station WHERE station_id=?",Integer.class,id)>0;
    }
    /** Canonical fact timestamp for curve/forecast orchestration. */
    public OffsetDateTime latestTs(String id) {
        return jdbc.queryForObject("SELECT MAX(ts_utc) FROM fact_15min WHERE station_id=?",OffsetDateTime.class,id);
    }
    public OffsetDateTime latestObservationTs(String id) {
        OffsetDateTime raw=jdbc.queryForObject("SELECT MAX(event_ts) FROM source_reading WHERE station_id=? AND is_current=TRUE AND row_status='ACCEPTED'",OffsetDateTime.class,id);
        OffsetDateTime fact=latestTs(id);
        return raw==null?fact:fact==null || raw.isAfter(fact)?raw:fact;
    }
    public record Target(Double value, OffsetDateTime time, String group) { }
    public record LiveConcentration(String stationId, OffsetDateTime from, OffsetDateTime to, List<Point> points) {
        public record Point(OffsetDateTime ts, Double value) { }
    }

    public LiveConcentration liveConcentration(String id) {
        if (!exists(id)) throw new ApiException(40401, HttpStatus.NOT_FOUND, "station not found: " + id);
        OffsetDateTime to = OffsetDateTime.now(clock);
        OffsetDateTime from = to.minusMinutes(30);
        List<LiveConcentration.Point> points = jdbc.query("""
                SELECT values_json, event_ts, source_group
                FROM (
                    SELECT values_json, event_ts, source_group,
                           ROW_NUMBER() OVER (PARTITION BY event_ts
                               ORDER BY CASE source_group WHEN 'GAS' THEN 0 WHEN 'GENERAL' THEN 1 ELSE 2 END,
                                        id DESC) AS source_rank
                    FROM source_reading
                    WHERE station_id=? AND is_current=TRUE AND row_status='ACCEPTED' AND has_target=TRUE
                      AND source_type IN ('JSON_STREAM','MANUAL') AND event_ts BETWEEN ? AND ?
                ) ranked
                WHERE source_rank=1
                ORDER BY event_ts DESC LIMIT 600
                """, (rs, n) -> {
            Target target = mapTarget(rs, n);
            return new LiveConcentration.Point(target.time(), target.value());
        }, id, from, to);
        return new LiveConcentration(id, from, to, points.reversed());
    }

    private List<Target> sourceTargets(String id, OffsetDateTime from, OffsetDateTime through) {
        String window = through == null ? "" : "AND event_ts BETWEEN ? AND ?";
        Object[] args = through == null ? new Object[]{id} : new Object[]{id, from, through};
        return jdbc.query("""
                SELECT values_json,event_ts,source_group FROM source_reading
                WHERE station_id=? AND is_current=TRUE AND row_status='ACCEPTED' AND has_target=TRUE
                %s
                ORDER BY event_ts DESC,id DESC LIMIT 200
                """.formatted(window),this::mapTarget,args);
    }

    private Target mapTarget(ResultSet rs, int row) throws SQLException {
        try {
            Map<String, Double> values = mapper.readValue(rs.getString("values_json"), new TypeReference<>() { });
            return new Target(values.get("rto_out_conc"), rs.getObject("event_ts", OffsetDateTime.class),
                    rs.getString("source_group"));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("invalid stored observation", ex);
        }
    }

    private Target preferredSource(List<Target> raw) {
        if (raw.isEmpty()) return null;
        OffsetDateTime newest = raw.getFirst().time();
        return raw.stream().filter(r -> !r.time().isBefore(newest.minusSeconds(60)))
                .min(Comparator.comparingInt((Target r) -> r.group().equals("GAS") ? 0 : r.group().equals("GENERAL") ? 1 : 2)
                        .thenComparing(Target::time, Comparator.reverseOrder())).orElseThrow();
    }

    public Target observedTarget(String id, OffsetDateTime from, OffsetDateTime through) {
        List<Target> raw = sourceTargets(id, from, through);
        // Managed values must use the source timestamp. The bucket can precede an actual future reading.
        var facts = jdbc.query("""
                SELECT rto_out_conc,ts_utc,raw_ts_utc,provenance_json FROM fact_15min
                WHERE station_id=? AND rto_out_conc IS NOT NULL AND ts_utc BETWEEN ? AND ?
                """, (rs, n) -> {
            OffsetDateTime reference = rs.getObject(2, OffsetDateTime.class);
            OffsetDateTime observedAt = rs.getObject(3, OffsetDateTime.class);
            String provenance = rs.getString(4);
            if (provenance != null) {
                try {
                    var target = mapper.readTree(provenance).path("fields").path("rto_out_conc");
                    if (!"LEGACY_UNVERIFIED".equals(target.path("status").asText())) return null;
                } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
                    return null;
                }
                observedAt = reference;
            }
            return new Target(rs.getDouble(1), observedAt == null ? reference : observedAt, "GENERAL");
        }, id, from.minusMinutes(1), through.plusMinutes(1));
        return facts.stream().filter(Objects::nonNull)
                .filter(t -> !t.time().isBefore(from) && !t.time().isAfter(through))
                .filter(t -> raw.isEmpty() || t.time().isAfter(raw.getFirst().time()))
                .max(Comparator.comparing(Target::time)).orElseGet(() -> preferredSource(raw));
    }

    public Double latestTarget(String id) {
        List<Target> raw = sourceTargets(id, null, null);
        List<Target> facts=jdbc.query("SELECT rto_out_conc,ts_utc FROM fact_15min WHERE station_id=? AND rto_out_conc IS NOT NULL ORDER BY ts_utc DESC LIMIT 1",
                (rs,n) -> new Target(rs.getDouble(1),rs.getObject(2,OffsetDateTime.class),"GENERAL"),id);
        if (raw.isEmpty()) return facts.isEmpty() ? null : facts.getFirst().value();
        return !facts.isEmpty() && facts.getFirst().time().isAfter(raw.getFirst().time())
                ? facts.getFirst().value() : preferredSource(raw).value();
    }
}
