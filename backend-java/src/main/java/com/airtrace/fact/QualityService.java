package com.airtrace.fact;

import com.airtrace.common.ApiException;
import com.airtrace.station.StationService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.stream.Collectors;
import java.util.List;

@Service
public class QualityService {
    private final JdbcTemplate jdbc;
    private final StationService stations;
    private final Clock clock;

    public QualityService(JdbcTemplate jdbc, StationService stations, Clock clock) {
        this.jdbc = jdbc;
        this.stations = stations;
        this.clock = clock;
    }

    public Summary summary(String stationId) {
        return summary(stationId,null,null);
    }
    public Summary summary(String stationId,OffsetDateTime from,OffsetDateTime to) {
        if (!stations.exists(stationId)) {
            throw new ApiException(40401, HttpStatus.NOT_FOUND, "station not found: " + stationId);
        }
        if ((from==null)!=(to==null)) throw new ApiException(40001,HttpStatus.BAD_REQUEST,"from and to must be provided together");
        OffsetDateTime end = to==null?FactTime.bucket(OffsetDateTime.now(clock)):to;
        OffsetDateTime start = from==null?end.minusMinutes(95L*15):from;
        if (!start.isEqual(FactTime.bucket(start)) || !end.isEqual(FactTime.bucket(end)) || start.isAfter(end)
                || Duration.between(start,end).compareTo(Duration.ofDays(31))>0) {
            throw new ApiException(40001,HttpStatus.BAD_REQUEST,"quality range requires 15-minute boundaries, from<=to and at most 31 days");
        }
        int expected=(int)(Duration.between(start,end).toMinutes()/15)+1;
        String complete = SeriesService.ALLOWED_METRICS.stream()
                .map(column -> column + " IS NOT NULL")
                .collect(Collectors.joining(" AND "));
        var result = jdbc.queryForMap("""
                SELECT COUNT(*) AS observed,
                    COALESCE(SUM(CASE WHEN quality='VALID' AND %s THEN 1 ELSE 0 END),0) AS valid,
                    COUNT(alignment_offset_sec) AS measured_offsets,
                    MAX(alignment_offset_sec) AS max_offset,
                    COUNT(source_skew_sec) AS measured_skew,MAX(source_skew_sec) AS max_skew
                FROM fact_15min WHERE station_id=? AND ts_utc>=? AND ts_utc<=?
                """.formatted(complete), stationId, start, end);
        int observed = ((Number) result.get("observed")).intValue();
        int valid = ((Number) result.get("valid")).intValue();
        int measured = ((Number) result.get("measured_offsets")).intValue();
        Double maxOffset = observed == 0 || measured != observed ? null : ((Number) result.get("max_offset")).doubleValue();
        int measuredSkew=((Number)result.get("measured_skew")).intValue();
        Double maxSkew=observed==0 || measuredSkew!=observed?null:((Number)result.get("max_skew")).doubleValue();
        List<SourceQuality> sources=jdbc.query("""
                SELECT source_id,source_group,COUNT(*) AS received,
                  SUM(CASE WHEN row_status='ACCEPTED' THEN 1 ELSE 0 END) AS accepted,
                  SUM(CASE WHEN row_status='REJECTED' THEN 1 ELSE 0 END) AS rejected,
                  SUM(CASE WHEN row_status='QUARANTINED' THEN 1 ELSE 0 END) AS quarantined,
                  SUM(CASE WHEN is_duplicate=TRUE THEN 1 ELSE 0 END) AS duplicated,
                  SUM(CASE WHEN row_status='ACCEPTED' AND reference_ts IS NULL THEN 1 ELSE 0 END) AS unaligned
                FROM source_reading WHERE station_id=? AND event_ts>=? AND event_ts<=?
                GROUP BY source_id,source_group ORDER BY source_id
                """,(rs,n) -> new SourceQuality(rs.getString("source_id"),rs.getString("source_group"),
                rs.getInt("received"),rs.getInt("accepted"),rs.getInt("rejected"),rs.getInt("quarantined"),rs.getInt("duplicated"),rs.getInt("unaligned")),
                stationId,start.minusSeconds(60),end.plusSeconds(60));
        OffsetDateTime latest = stations.latestObservationTs(stationId);
        Long freshness = latest == null ? null : Duration.between(latest, OffsetDateTime.now(clock)).getSeconds();
        return new Summary(stationId,start,end,expected,observed,valid,
                Math.round(valid/(double)expected*1000.0)/10.0,0.0,maxOffset,freshness,
                "Completeness requires 25 valid original fields; no interpolation. Source counts include boundary +/-60s. Unparseable times are reported per batch; legacy provenance is unknown.",
                maxSkew,sources);
    }

    public record Summary(String stationId, OffsetDateTime windowFrom, OffsetDateTime windowTo,
                          int expectedCount, int observedCount, int validCount, double completeness,
                          double imputedRatio, Double maxOffsetSec, Long freshnessSec, String note,
                          Double maxSourceSkewSec,List<SourceQuality> bySource) { }
    public record SourceQuality(String sourceId,String sourceGroup,int received,int accepted,int rejected,int quarantined,int duplicated,int unaligned) { }
}
