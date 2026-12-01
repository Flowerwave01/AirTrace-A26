package com.airtrace.fact;

import com.airtrace.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import java.util.Map;
import java.util.List;

import java.time.OffsetDateTime;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Facts", description = "数据接入与时序查询")
public class FactController {

    private final IngestService ingestService;
    private final SeriesService seriesService;
    private final QualityService qualityService;

    public FactController(IngestService ingestService, SeriesService seriesService, QualityService qualityService) {
        this.ingestService = ingestService;
        this.seriesService = seriesService;
        this.qualityService = qualityService;
    }

    @GetMapping("/data-quality/summary")
    @Operation(summary = "融合质量：支持历史时间范围；默认当前96桶，无插值")
    public ApiResponse<QualityService.Summary> quality(@RequestParam(defaultValue = "A01") String stationId,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required=false) @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to) {
        return ApiResponse.ok(qualityService.summary(stationId,from,to));
    }

    @PostMapping("/ingest/readings")
    @Operation(summary = "JSON实时/批量接入，允许独立来源的部分字段，保存原始频率")
    public ApiResponse<IngestResult> ingest(@Valid @RequestBody IngestRequest request) {
        return ApiResponse.ok(ingestService.ingest(request));
    }

    @PostMapping(value="/ingest/files",consumes="multipart/form-data")
    @Operation(summary="上传历史数据文件（CSV、XLSX、XLS）",
            description="CSV 支持 UTF-8 和 GB18030。Excel 仅读第一张工作表，首个非空行为表头，支持文本时间戳与 Excel 日期单元格。")
    public ApiResponse<IngestResult> file(@RequestParam MultipartFile file,@RequestParam String stationId,
            @RequestParam(required=false) String sourceId,@RequestParam(defaultValue="GENERAL") String sourceGroup,
            @RequestParam(defaultValue="UTF-8") String encoding) {
        return ApiResponse.ok(ingestService.ingestFile(file,stationId,sourceId,sourceGroup,encoding));
    }

    @GetMapping("/ingest/batches/{batchId}")
    public ApiResponse<Map<String,Object>> batch(@PathVariable String batchId) {
        return ApiResponse.ok(ingestService.batch(batchId));
    }
    @GetMapping("/ingest/batches/{batchId}/rows")
    public ApiResponse<List<IngestService.SourceView>> batchRows(@PathVariable String batchId,
                                                               @RequestParam(defaultValue="100") int limit) {
        return ApiResponse.ok(ingestService.rows(batchId,limit));
    }
    @GetMapping("/stations/{stationId}/fusion")
    @Operation(summary="追溯15分钟事实：字段来源、原始时间、冲突与原始记录")
    public ApiResponse<Map<String,Object>> trace(@PathVariable String stationId,
            @RequestParam @DateTimeFormat(iso=DateTimeFormat.ISO.DATE_TIME) OffsetDateTime at) {
        return ApiResponse.ok(ingestService.trace(stationId,at));
    }
    @GetMapping("/ingest/capabilities")
    public ApiResponse<Map<String,Object>> capabilities() {
        return ApiResponse.ok(Map.of("json","IMPLEMENTED","csv","IMPLEMENTED","excel","IMPLEMENTED",
                "excelFormats",List.of("xlsx","xls"),"excelMaxFileMb",ExcelFileParser.MAX_FILE_MB,
                "excelMaxRows",ExcelFileParser.MAX_ROWS,"encodings",List.of("UTF-8","GB18030"),
                "interpolation",false,"alignment","nearest 15m reference, offset<=60s AND source span<=60s"));
    }

    @GetMapping("/stations/{stationId}/series")
    @Operation(summary = "站点时序查询")
    public ApiResponse<SeriesResponse> series(
            @PathVariable String stationId,
            @RequestParam(defaultValue = "rto_out_conc") String metric,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to
    ) {
        return ApiResponse.ok(seriesService.query(stationId, metric, from, to));
    }
}
