package com.airtrace.station;

import com.airtrace.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/stations")
@Tag(name = "Stations", description = "站点")
public class StationController {

    private final StationService stationService;

    public StationController(StationService stationService) {
        this.stationService = stationService;
    }

    @GetMapping
    @Operation(summary = "站点列表")
    public ApiResponse<List<StationView>> list() {
        return ApiResponse.ok(stationService.list());
    }

    @GetMapping("/{stationId}/live-concentration")
    @Operation(summary = "近30分钟实时浓度，按原始采样时间返回最近最多600点")
    public ApiResponse<StationService.LiveConcentration> liveConcentration(@PathVariable String stationId) {
        return ApiResponse.ok(stationService.liveConcentration(stationId));
    }
}
