package com.airtrace.forecast;

import com.airtrace.common.ApiResponse;
import com.airtrace.common.ApiException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.OffsetDateTime;

@RestController
@RequestMapping("/api/v1/stations/{stationId}/forecast")
@Tag(name = "Forecast", description = "原预测契约兼容入口；当前仅历史回放演示，非模型预测")
public class ForecastController {

    private final ForecastService forecastService;

    public ForecastController(ForecastService forecastService) {
        this.forecastService = forecastService;
    }

    @GetMapping
    @Operation(summary = "6小时曲线兼容接口（当前历史回放，非模型预测）")
    public ApiResponse<ForecastView> forecast(
            @PathVariable String stationId,
            @RequestParam(defaultValue = "6h") String horizon,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime issuedAt
    ) {
        if (!"6h".equalsIgnoreCase(horizon)) {
            throw new ApiException(40001, HttpStatus.BAD_REQUEST, "only horizon=6h is supported in B1");
        }
        return ApiResponse.ok(forecastService.forecast(stationId, issuedAt));
    }
}
