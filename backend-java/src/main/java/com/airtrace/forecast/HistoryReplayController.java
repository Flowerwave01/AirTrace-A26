package com.airtrace.forecast;

import com.airtrace.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/stations/{stationId}/demo")
@Tag(name = "Demo", description = "CSV 片段回放，非模型预测")
public class HistoryReplayController {
    private final ForecastService service;
    public HistoryReplayController(ForecastService service) { this.service = service; }

    @GetMapping("/history-replay")
    @Operation(summary = "提取6小时历史片段（exceedance/normal），不需要训练模型")
    public ApiResponse<ForecastView> replay(@PathVariable String stationId,
                                           @RequestParam(defaultValue = "exceedance") String scenario) {
        return ApiResponse.ok(service.historyReplay(stationId, scenario));
    }
}
