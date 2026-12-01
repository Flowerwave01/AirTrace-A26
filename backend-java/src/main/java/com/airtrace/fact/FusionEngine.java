package com.airtrace.fact;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** Rebuild one native fact from current source snapshots. At most 60s offset AND 60s source skew. */
@Service
public class FusionEngine {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    public FusionEngine(JdbcTemplate jdbc, ObjectMapper mapper) { this.jdbc = jdbc; this.mapper = mapper; }

    public record Candidate(long id, String sourceId, String group, OffsetDateTime time,
                            Map<String,Double> values, Map<String,Object> origins) { }
    private record Choice(Candidate row, double value, int priority, double offset) { }

    public static OffsetDateTime reference(OffsetDateTime ts) {
        OffsetDateTime floor = FactTime.bucket(ts);
        OffsetDateTime nearest = Duration.between(floor, ts).compareTo(Duration.ofSeconds(450)) <= 0
                ? floor : floor.plusMinutes(15);
        return Math.abs(Duration.between(nearest, ts).toNanos() / 1e9) <= 60 ? nearest : null;
    }
    public List<Candidate> candidates(String station, OffsetDateTime reference) {
        return jdbc.query("""
                SELECT * FROM source_reading WHERE station_id=? AND reference_ts=?
                AND is_current=TRUE AND row_status='ACCEPTED' ORDER BY event_ts,source_id,id
                """, (rs, n) -> new Candidate(rs.getLong("id"), rs.getString("source_id"), rs.getString("source_group"),
                rs.getObject("event_ts", OffsetDateTime.class), read(rs.getString("values_json"), new TypeReference<>() { }),
                read(rs.getString("origins_json"), new TypeReference<>() { })), station, reference);
    }
    private double offset(OffsetDateTime a, OffsetDateTime b) {
        return Math.abs(Duration.between(a,b).toNanos()/1e9);
    }
    private Comparator<Choice> order() {
        return Comparator.comparingInt(Choice::priority).thenComparingDouble(Choice::offset)
                .thenComparing(c -> c.row().time()).thenComparing(c -> c.row().sourceId());
    }
    private Map<String,Choice> choose(List<Candidate> rows, OffsetDateTime start, OffsetDateTime ref) {
        Map<String,Choice> result = new TreeMap<>();
        for (Candidate row : rows) {
            if (row.time().isBefore(start) || row.time().isAfter(start.plusSeconds(60))) continue;
            for (var field : row.values().entrySet()) {
                int priority = row.group().equals(ReadingNormalizer.groupFor(field.getKey())) ? 0
                        : row.group().equals("GENERAL") ? 1 : 2;
                Choice choice = new Choice(row, field.getValue(), priority, offset(row.time(),ref));
                Choice old = result.get(field.getKey());
                if (old == null || order().compare(choice, old) < 0) result.put(field.getKey(), choice);
            }
        }
        return result;
    }
    public void rebuild(String station, OffsetDateTime ref, String batchId) {
        List<Candidate> rows = candidates(station, ref);
        Map<String,Choice> best = Map.of();
        long bestPriority = Long.MAX_VALUE;
        double bestDistance = Double.MAX_VALUE;
        OffsetDateTime bestStart = null;
        // Deterministic coherent window: maximize available fields, then primary-source preference,
        // then total offset. All underlying records remain available for trace, even if unselected.
        for (Candidate start : rows) {
            Map<String,Choice> next = choose(rows, start.time(), ref);
            long priority = next.values().stream().mapToLong(Choice::priority).sum();
            double distance = next.values().stream().mapToDouble(Choice::offset).sum();
            if (next.size() > best.size() || (next.size() == best.size() &&
                    (priority < bestPriority || (priority == bestPriority && distance < bestDistance)))) {
                best = next; bestPriority = priority; bestDistance = distance;
                bestStart = start.time();
            }
        }
        if (best.isEmpty()) return;
        Map<String,Double> values = new TreeMap<>();
        Map<String,Object> fields = new TreeMap<>();
        List<Map<String,Object>> conflicts = new ArrayList<>();
        OffsetDateTime min = null, max = null;
        double maximumOffset = 0;
        for (var entry : best.entrySet()) {
            String metric = entry.getKey(); Choice selection = entry.getValue(); Candidate row = selection.row();
            values.put(metric, selection.value());
            Map<String,Object> provenance = new LinkedHashMap<>();
            provenance.put("sourceReadingId",row.id()); provenance.put("sourceId",row.sourceId());
            provenance.put("eventTs",row.time().toString()); provenance.put("offsetSec",selection.offset());
            provenance.put("status","VALID"); provenance.put("origin",row.origins().get(metric));
            fields.put(metric,provenance);
            if (min == null || row.time().isBefore(min)) min = row.time();
            if (max == null || row.time().isAfter(max)) max = row.time();
            maximumOffset = Math.max(maximumOffset,selection.offset());
            Set<Double> alternatives = rows.stream().filter(r -> r.values().containsKey(metric))
                    .map(r -> r.values().get(metric)).collect(Collectors.toSet());
            boolean sourceDisagreement = rows.stream().anyMatch(r -> !r.sourceId().equals(row.sourceId())
                    && r.values().containsKey(metric) && ReadingNormalizer.different(r.values().get(metric),selection.value()));
            if (sourceDisagreement) conflicts.add(Map.of("field",metric,"selectedSourceId",row.sourceId(),
                    "selectedValue",selection.value(),"candidateValues",alternatives,
                    "policy","coherent-window, primary-group, nearest-time, earlier-time, source-id"));
        }
        // Preserve legacy values without fabricating their provenance. Only these legacy fields are
        // carried forward; managed values always come from the source snapshots above.
        boolean legacy = false;
        var old = jdbc.queryForList("SELECT * FROM fact_15min WHERE station_id=? AND ts_utc=?",station,ref);
        if (!old.isEmpty()) {
            Map<String,Object> previousFields = Map.of();
            String previousJson = jdbc.queryForObject("SELECT provenance_json FROM fact_15min WHERE station_id=? AND ts_utc=?",
                    String.class,station,ref);
            if (previousJson != null) previousFields = read(previousJson,new TypeReference<Map<String,Object>>() { });
            Object pf = previousFields.get("fields");
            Map<?,?> previous = pf instanceof Map<?,?> map ? map : Map.of();
            for (String metric : SeriesService.ALLOWED_METRICS) {
                Object p = previous.get(metric);
                boolean unknown = previousJson == null || p instanceof Map<?,?> map && "LEGACY_UNVERIFIED".equals(map.get("status"));
                if (!values.containsKey(metric) && unknown && old.getFirst().get(metric) instanceof Number n) {
                    values.put(metric,n.doubleValue()); fields.put(metric,Map.of("status","LEGACY_UNVERIFIED")); legacy = true;
                }
            }
        }
        List<String> columns = SeriesService.ALLOWED_METRICS.stream().sorted().toList();
        String names = String.join(",",columns);
        String placeholders = String.join(",",Collections.nCopies(columns.size(),"?"));
        double skew = Duration.between(min,max).toNanos()/1e9;
        Set<Long> selectedIds=best.values().stream().map(c -> c.row().id()).collect(Collectors.toSet());
        List<Map<String,Object>> excluded=new ArrayList<>();
        for (Candidate candidate:rows) if (!selectedIds.contains(candidate.id())) {
            boolean outside=candidate.time().isBefore(bestStart) || candidate.time().isAfter(bestStart.plusSeconds(60));
            excluded.add(Map.of("sourceReadingId",candidate.id(),"sourceId",candidate.sourceId(),"eventTs",candidate.time().toString(),
                    "reason",outside?"OUTSIDE_SELECTED_60S_WINDOW":"LOWER_PRIORITY_OR_FARTHER_TIME"));
        }
        Map<String,Object> provenance = Map.of("fields",fields,"conflicts",conflicts,"excludedSources",excluded,
                "missingFields",SeriesService.ALLOWED_METRICS.stream().filter(metric -> !values.containsKey(metric)).sorted().toList(),
                "candidateRecordIds",rows.stream().map(Candidate::id).toList(),
                "policy","15-minute reference; abs offset <=60s; chosen source span <=60s; no interpolation");
        List<Object> args = new ArrayList<>(); args.add(station); args.add(ref);
        for (String name : columns) args.add(values.get(name));
        args.add(values.size() == 25 && !legacy ? "VALID" : "MISSING"); args.add("FUSED"); args.add(batchId);
        args.add(max); args.add(legacy ? null : maximumOffset); args.add(legacy ? null : skew); args.add(json(provenance));
        jdbc.update("MERGE INTO fact_15min(station_id,ts_utc," + names + ",quality,source,batch_id,raw_ts_utc,alignment_offset_sec,source_skew_sec,provenance_json,fusion_managed,received_at)"
                + " KEY(station_id,ts_utc) VALUES (?, ?," + placeholders + ",?,?,?,?,?,?,?,TRUE,CURRENT_TIMESTAMP)",args.toArray());
        if (!conflicts.isEmpty()) jdbc.update("""
                INSERT INTO ingest_issue(station_id,batch_id,row_index,issue_type,reason,payload_json)
                VALUES (?,?,0,'SOURCE_CONFLICT','Source values differ; deterministic selection recorded',?)
                """,station,batchId,json(conflicts));
    }
    public String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (Exception ex) { throw new IllegalStateException("cannot preserve fusion evidence",ex); }
    }
    public <T> T read(String value, TypeReference<T> type) {
        try { return mapper.readValue(value,type); }
        catch (Exception ex) { throw new IllegalStateException("invalid persisted fusion data",ex); }
    }
}
