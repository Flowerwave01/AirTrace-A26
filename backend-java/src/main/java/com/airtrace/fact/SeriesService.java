package com.airtrace.fact;

import com.airtrace.common.ApiException;
import com.airtrace.station.StationService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.ResultSetMetaData;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class SeriesService {

    public static final Set<String> ALLOWED_METRICS = Set.of(
            "ambient_temp", "ambient_humidity", "ambient_pressure",
            "coating_flow", "coating_conc", "coating_temp", "coating_pressure",
            "rotor_speed", "adsorption_fan_power", "desorption_fan_power",
            "rotor_inlet_temp", "rotor_inlet_humid", "desorption_temp",
            "concentrated_flow", "concentrated_conc", "concentrated_temp", "concentrated_pressure",
            "rto_in_flow", "rto_in_conc", "rto_in_temp", "rto_in_pressure",
            "burner_gas_flow", "combustion_temp", "rto_out_conc", "rto_out_temp"
    );

    private final JdbcTemplate jdbc;
    private final StationService stationService;

    public SeriesService(JdbcTemplate jdbc, StationService stationService) {
        this.jdbc = jdbc;
        this.stationService = stationService;
    }

    public SeriesResponse query(
            String stationId,
            String metric,
            OffsetDateTime from,
            OffsetDateTime to
    ) {
        if (!stationService.exists(stationId)) {
            throw new ApiException(40401, HttpStatus.NOT_FOUND, "station not found: " + stationId);
        }
        String column = metric == null || metric.isBlank() ? "rto_out_conc" : metric;
        if (!ALLOWED_METRICS.contains(column)) {
            throw new ApiException(40001, HttpStatus.BAD_REQUEST, "unsupported metric: " + column);
        }

        List<Object> args = new ArrayList<>();
        args.add(stationId);
        StringBuilder sql = new StringBuilder("""
                SELECT ts_utc, %s AS "value", quality
                  FROM fact_15min
                 WHERE station_id = ?
                """.formatted(column));
        if (from != null) {
            sql.append(" AND ts_utc >= ?");
            args.add(from);
        }
        if (to != null) {
            sql.append(" AND ts_utc <= ?");
            args.add(to);
        }
        boolean defaultWindow = from == null && to == null;
        sql.append(defaultWindow ? " ORDER BY ts_utc DESC LIMIT 96" : " ORDER BY ts_utc ASC LIMIT 5000");

        List<SeriesPoint> points = jdbc.query(
                sql.toString(),
                (rs, rowNum) -> new SeriesPoint(
                        rs.getObject("ts_utc", OffsetDateTime.class),
                        rs.getObject("value", Double.class),
                        rs.getString("quality")
                ),
                args.toArray()
        );
        if (defaultWindow) {
            Collections.reverse(points);
        }
        return new SeriesResponse(
                stationId,
                "15m",
                "clean",
                List.of(column),
                points
        );
    }

    /**
     * 取最近 N 条宽表记录，按时间正序返回；字段名保持 snake_case，直接供 Python 使用。
     */
    public List<Map<String, Object>> loadWindow(String stationId, int limit) {
        String sql = """
                SELECT ts_utc AS "timestamp",
                       ambient_temp, ambient_humidity, ambient_pressure,
                       coating_flow, coating_conc, coating_temp, coating_pressure,
                       rotor_speed, adsorption_fan_power, desorption_fan_power,
                       rotor_inlet_temp, rotor_inlet_humid, desorption_temp,
                       concentrated_flow, concentrated_conc, concentrated_temp, concentrated_pressure,
                       rto_in_flow, rto_in_conc, rto_in_temp, rto_in_pressure,
                       burner_gas_flow, combustion_temp, rto_out_conc, rto_out_temp
                  FROM fact_15min
                 WHERE station_id = ?
                 ORDER BY ts_utc DESC
                 LIMIT ?
                """;
        List<Map<String, Object>> rows = jdbc.query(
                sql,
                (rs, rowNum) -> {
                    ResultSetMetaData meta = rs.getMetaData();
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        row.put(meta.getColumnLabel(i).toLowerCase(), rs.getObject(i));
                    }
                    return row;
                },
                stationId,
                limit
        );
        Collections.reverse(rows);
        return rows;
    }
}
