package com.airtrace.system;

import com.airtrace.common.ApiResponse;
import com.airtrace.config.AppProperties;
import com.airtrace.forecast.PythonForecastClient;
import com.airtrace.forecast.BacktestStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.management.ManagementFactory;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/system")
@Tag(name = "System", description = "系统状态")
public class SystemController {

    private final JdbcTemplate jdbc;
    private final PythonForecastClient pythonClient;
    private final AppProperties properties;

    public SystemController(
            JdbcTemplate jdbc,
            PythonForecastClient pythonClient,
            AppProperties properties
    ) {
        this.jdbc = jdbc;
        this.pythonClient = pythonClient;
        this.properties = properties;
    }

    @GetMapping("/status")
    @Operation(summary = "Java / H2 / Python 状态")
    public ApiResponse<Map<String, Object>> status() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("app", Map.of(
                "status", "UP",
                "name", "airtrace-backend",
                "version", "0.2.0-demo",
                "uptimeSec", ManagementFactory.getRuntimeMXBean().getUptime() / 1000
        ));
        body.put("database", databaseStatus());
        body.put("modelService", Map.of(
                "status", pythonClient.healthy() ? "UP" : "DOWN",
                "baseUrl", properties.python().baseUrl(),
                "mode", "HISTORY_REPLAY", "modelLoaded", false, "isDemo", true,
                "modelIntegrationStatus", "RESERVED"
        ));
        body.put("backtest", BacktestStatus.notRun());
        body.put("time", OffsetDateTime.now().toString());
        return ApiResponse.ok(body);
    }

    @GetMapping("/backtest")
    @Operation(summary = "回测占位：NOT_RUN，所有指标为null")
    public ApiResponse<BacktestStatus> backtest() {
        return ApiResponse.ok(BacktestStatus.notRun());
    }

    private Map<String, Object> databaseStatus() {
        try {
            Integer value = jdbc.queryForObject("SELECT 1", Integer.class);
            return Map.of("status", "UP", "type", "H2", "probe", value == null ? 0 : value);
        } catch (Exception ex) {
            return Map.of("status", "DOWN", "type", "H2", "error", ex.getMessage());
        }
    }
}
