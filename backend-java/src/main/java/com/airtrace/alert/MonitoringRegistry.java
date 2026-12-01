package com.airtrace.alert;

import com.airtrace.common.ApiException;
import com.airtrace.station.StationService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
public class MonitoringRegistry {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final StationService stations;
    public MonitoringRegistry(JdbcTemplate jdbc,Clock clock,StationService stations) {
        this.jdbc=jdbc; this.clock=clock; this.stations=stations;
    }
    public boolean isFreshLiveTarget(String source, OffsetDateTime time, OffsetDateTime asOf) {
        return Set.of("JSON_STREAM","MANUAL").contains(source)
                && !time.isBefore(asOf.minusMinutes(30)) && !time.isAfter(asOf.plusSeconds(60));
    }
    public void armIfAbsent(String station, OffsetDateTime asOf) {
        jdbc.update("""
                INSERT INTO station_monitor(station_id,enabled,started_at)
                SELECT ?,TRUE,? WHERE NOT EXISTS(SELECT 1 FROM station_monitor WHERE station_id=?)
                """,station,asOf,station);
    }
    @Transactional public Map<String,Object> set(String station,boolean enabled) {
        if(!stations.exists(station)) throw new ApiException(40401,HttpStatus.NOT_FOUND,"station not found");
        jdbc.queryForObject("SELECT station_id FROM station WHERE station_id=? FOR UPDATE",String.class,station);
        jdbc.update("MERGE INTO station_monitor(station_id,enabled,started_at) KEY(station_id) VALUES (?,?,?)",
                station,enabled,OffsetDateTime.now(clock));
        return Map.of("stationId",station,"enabled",enabled,"startedAt",OffsetDateTime.now(clock));
    }
    public List<Map<String,Object>> status() {
        return jdbc.query("""
                SELECT s.station_id,m.enabled,m.started_at,m.last_scan_at,m.scan_count,m.last_error
                FROM station s LEFT JOIN station_monitor m ON s.station_id=m.station_id ORDER BY s.station_id
                """,(rs,n) -> {
            Map<String,Object> out=new LinkedHashMap<>(); out.put("stationId",rs.getString(1));
            out.put("enabled",rs.getBoolean(2)); out.put("startedAt",rs.getObject(3));
            out.put("lastScanAt",rs.getObject(4)); out.put("scanCount",rs.getLong(5)); out.put("lastError",rs.getString(6)); return out;
        });
    }
}
