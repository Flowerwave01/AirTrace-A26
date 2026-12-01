package com.airtrace.alert;

import com.airtrace.common.ApiResponse;
import com.airtrace.stream.SseHub;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.*;
import java.time.OffsetDateTime;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class MonitoringController {
    private final MonitoringRegistry registry;
    private final AlertScanner scanner;
    private final AlertSettings settings;
    private final SseHub hub;
    public MonitoringController(MonitoringRegistry registry,AlertScanner scanner,AlertSettings settings,SseHub hub) {
        this.registry=registry; this.scanner=scanner; this.settings=settings; this.hub=hub;
    }
    @GetMapping("/monitoring/status") public ApiResponse<?> status() {
        return ApiResponse.ok(Map.of("scannerEnabled",settings.scanEnabled(),"intervalMs",settings.scanIntervalMs(),
                "stations",registry.status(),"sse",hub.status(),"rules",settings,
                "modelTraining","NOT_RUN","backtest","NOT_RUN"));
    }
    @PostMapping("/stations/{stationId}/monitoring") public ApiResponse<?> set(@PathVariable String stationId,
            @Valid @RequestBody Toggle request) { return ApiResponse.ok(registry.set(stationId,request.enabled())); }
    @PostMapping("/stations/{stationId}/demo/alert-scan") public ApiResponse<?> demo(@PathVariable String stationId,
            @Valid @RequestBody DemoScan request) { return ApiResponse.ok(scanner.scanDemo(stationId,request.at())); }
    public record Toggle(@NotNull Boolean enabled) { }
    public record DemoScan(@NotNull OffsetDateTime at) { }
}
