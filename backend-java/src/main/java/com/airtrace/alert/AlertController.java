package com.airtrace.alert;

import com.airtrace.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RequestBody;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

@RestController
@RequestMapping("/api/v1/alerts")
@Tag(name = "Alerts", description = "预警")
public class AlertController {

    private final AlertService alertService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    @GetMapping
    @Operation(summary = "预警列表")
    public ApiResponse<List<AlertView>> list(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "50") int limit
    ) {
        return ApiResponse.ok(alertService.list(status, limit));
    }

    @PostMapping("/{alertId}/ack")
    @Operation(summary = "确认预警")
    public ApiResponse<AlertView> acknowledge(@PathVariable String alertId,
                                             @Valid @RequestBody(required = false) AckRequest request) {
        return ApiResponse.ok(alertService.acknowledge(alertId,
                request == null ? "demo-user" : request.operator(), request == null ? null : request.note()));
    }

    @PostMapping("/{alertId}/close")
    @Operation(summary = "关闭已确认预警（必须填写操作人与原因）")
    public ApiResponse<AlertView> close(@PathVariable String alertId, @Valid @RequestBody CloseRequest request) {
        return ApiResponse.ok(alertService.close(alertId, request.operator(), request.reason()));
    }

    public record AckRequest(@NotBlank @Size(max = 64) String operator, @Size(max = 512) String note) { }
    public record CloseRequest(@NotBlank @Size(max = 64) String operator,
                               @NotBlank @Size(max = 512) String reason) { }
}
