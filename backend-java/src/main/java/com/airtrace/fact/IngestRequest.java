package com.airtrace.fact;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public record IngestRequest(
        @NotBlank String stationId,
        String source,
        String batchId,
        @NotEmpty @Size(max = 1000) List<@NotNull Map<String,Object>> readings,
        @Size(max = 64) String sourceId,
        String sourceGroup,
        Map<String,String> units
) {
}
