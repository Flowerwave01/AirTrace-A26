package com.airtrace.overview;

import com.airtrace.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/park")
@Tag(name = "Overview", description = "园区总览")
public class OverviewController {

    private final OverviewService overviewService;

    public OverviewController(OverviewService overviewService) {
        this.overviewService = overviewService;
    }

    @GetMapping("/overview")
    @Operation(summary = "园区总览")
    public ApiResponse<OverviewView> overview(
            @RequestParam(defaultValue = "park-ql") String parkId
    ) {
        return ApiResponse.ok(overviewService.overview(parkId));
    }
}
