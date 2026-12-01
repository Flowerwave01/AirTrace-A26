package com.airtrace.fact;

import java.util.List;

public record IngestResult(
        String batchId,
        int accepted,
        int rejected,
        int duplicated,
        int quarantined,
        List<String> qualityWarnings,
        int received,
        int issueFields,
        int unaligned,
        int fusedBuckets,
        String sourceId
) {
}
