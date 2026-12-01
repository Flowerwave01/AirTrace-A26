package com.airtrace.fact;

import com.airtrace.alert.AlertService;
import com.airtrace.common.ApiException;
import com.airtrace.station.StationService;
import com.fasterxml.jackson.core.type.TypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import com.airtrace.alert.MonitoringRegistry;
import com.airtrace.stream.LiveEvent;
import org.springframework.context.ApplicationEventPublisher;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class IngestService {
    private final JdbcTemplate jdbc;
    private final StationService stations;
    private final AlertService alerts;
    private final ReadingNormalizer normalizer;
    private final ExcelFileParser excelParser;
    private final FusionEngine fusion;
    private final MonitoringRegistry monitoring;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    public IngestService(JdbcTemplate jdbc, StationService stations, AlertService alerts,
                         ReadingNormalizer normalizer, ExcelFileParser excelParser, FusionEngine fusion, MonitoringRegistry monitoring,
                         ApplicationEventPublisher events, Clock clock) {
        this.jdbc=jdbc; this.stations=stations; this.alerts=alerts; this.normalizer=normalizer; this.fusion=fusion;
        this.excelParser=excelParser; this.monitoring=monitoring; this.events=events; this.clock=clock;
    }
    private static final class Batch {
        String id, station, sourceId, source, group;
        Map<String,String> units;
        int received, accepted, rejected, duplicated, quarantined, issueFields, unaligned;
        boolean sawFreshLiveTarget, sawObservedLiveTarget;
        OffsetDateTime asOf;
        final Set<OffsetDateTime> references = new TreeSet<>();
        final List<String> warnings = new ArrayList<>();
    }
    private ApiException bad(String text) { return new ApiException(40001,HttpStatus.BAD_REQUEST,text); }

    private Batch begin(String station,String source,String sourceId,String group,String clientBatch,
                        Map<String,String> units,String filename) {
        if (!stations.exists(station)) throw new ApiException(40401,HttpStatus.NOT_FOUND,"station not found: "+station);
        // Serialize writes for this station in the transaction; no broker or background job required.
        jdbc.queryForObject("SELECT station_id FROM station WHERE station_id=? FOR UPDATE",String.class,station);
        Batch b=new Batch(); b.station=station; b.asOf=OffsetDateTime.now(clock);
        b.source=source==null || source.isBlank()?"JSON_STREAM":source;
        if (!Set.of("JSON_STREAM","CSV_HISTORY","EXCEL_REPORT","MANUAL").contains(b.source)) throw bad("unsupported source");
        b.sourceId=sourceId==null || sourceId.isBlank()?b.source:sourceId.strip();
        if (!b.sourceId.matches("[A-Za-z0-9_-]{1,64}")) throw bad("sourceId must use 1..64 letters/digits/_/-");
        b.group=group==null || group.isBlank()?"GENERAL":group.toUpperCase(Locale.ROOT);
        if (!Set.of("GENERAL","GAS","EQUIPMENT","WEATHER").contains(b.group)) throw bad("unsupported sourceGroup");
        if (clientBatch!=null && clientBatch.length()>64) throw bad("batchId must be at most 64 characters");
        var groups=jdbc.queryForList("SELECT source_group FROM source_reading WHERE station_id=? AND source_id=? AND row_status='ACCEPTED' LIMIT 1",station,b.sourceId);
        if (!groups.isEmpty() && !b.group.equals(groups.getFirst().get("source_group"))) throw bad("sourceGroup cannot change for an existing sourceId");
        b.id="B-"+UUID.randomUUID(); b.units=units;
        jdbc.update("""
                INSERT INTO ingest_batch(batch_id,request_batch_id,station_id,source_id,source_type,source_group,file_name)
                VALUES (?,?,?,?,?,?,?)
                """,b.id,clientBatch,station,b.sourceId,b.source,b.group,filename);
        return b;
    }
    @Transactional
    public IngestResult ingest(IngestRequest request) {
        Batch b=begin(request.stationId(),request.source(),request.sourceId(),request.sourceGroup(),request.batchId(),request.units(),null);
        for (int i=0;i<request.readings().size();i++) {
            var row=request.readings().get(i);
            row(b,row,fusion.json(row),i+1);
        }
        return finish(b);
    }
    @Transactional
    public IngestResult ingestFile(MultipartFile file,String station,String sourceId,String group,String encoding) {
        String filename=Objects.toString(file.getOriginalFilename(),"upload.csv");
        String lower=filename.toLowerCase(Locale.ROOT);
        boolean excel=lower.endsWith(".xlsx") || lower.endsWith(".xls");
        if (!excel && !lower.endsWith(".csv")) throw bad("supported file extensions are .csv, .xlsx and .xls");
        if (file.isEmpty()) throw bad("file is empty");
        String format=excel?"Excel":"CSV";
        int maxFileMb=excel?ExcelFileParser.MAX_FILE_MB:50;
        if (file.getSize()>maxFileMb*1024L*1024) throw bad(format+" file exceeds "+maxFileMb+"MB");
        Charset charset=excel?StandardCharsets.UTF_8:csvCharset(encoding);
        TabularFileParser parser=excel?excelParser:new CsvFileParser();
        Batch b=begin(station,excel?"EXCEL_REPORT":"CSV_HISTORY",sourceId,group,null,Map.of(),
                filename.substring(0,Math.min(255,filename.length())));
        try (var input=file.getInputStream()) {
            parser.parse(input,charset,r -> {
                if (!excel && b.received>=100000) throw bad("CSV limit is 100000 data records");
                row(b,r.fields(),r.raw(),r.index());
            });
        } catch (java.io.IOException | IllegalArgumentException ex) {
            throw bad(format+" parse failed: "+ex.getMessage());
        }
        if (b.received==0) throw bad(format+" contains no data records");
        return finish(b);
    }
    private Charset csvCharset(String encoding) {
        if (encoding==null || encoding.equalsIgnoreCase("UTF-8") || encoding.equalsIgnoreCase("UTF-8-SIG")) return StandardCharsets.UTF_8;
        if (encoding.equalsIgnoreCase("GB18030")) return Charset.forName("GB18030");
        throw bad("encoding must be UTF-8 or GB18030");
    }
    private record Previous(Map<String,Double> values,Map<String,Object> origins) { }
    private void row(Batch b,Map<String,Object> input,String raw,int index) {
        b.received++;
        OffsetDateTime time=null,ref=null;
        Map<String,Double> values=new LinkedHashMap<>();
        Map<String,Object> origins=new LinkedHashMap<>();
        List<ReadingNormalizer.Issue> issues=new ArrayList<>();
        boolean duplicate=false;
        String status;
        try {
            var normalized=normalizer.normalize(input,b.units,b.station);
            time=normalized.time(); ref=FusionEngine.reference(time);
            issues.addAll(normalized.issues());
            if (normalized.values().isEmpty()) {
                status=issues.stream().anyMatch(i -> i.type().equals("INVALID_FIELD") || i.type().equals("FIELD_CONFLICT"))?"QUARANTINED":"REJECTED";
                if (issues.isEmpty()) issues.add(new ReadingNormalizer.Issue("_row","NO_VALUES","no usable sensor fields"));
            } else {
                var previous=jdbc.query("""
                        SELECT values_json,origins_json FROM source_reading WHERE station_id=? AND source_id=?
                        AND event_ts=? AND is_current=TRUE ORDER BY id DESC LIMIT 1
                        """,(rs,n) -> new Previous(fusion.read(rs.getString(1),new TypeReference<>() { }),
                        fusion.read(rs.getString(2),new TypeReference<>() { })),b.station,b.sourceId,time);
                if (!previous.isEmpty()) {
                    duplicate=true;
                    b.duplicated++; values.putAll(previous.getFirst().values()); origins.putAll(previous.getFirst().origins());
                    issue(b,index,"_row","DUPLICATE","same source and original timestamp; valid fields updated",raw);
                }
                values.putAll(normalized.values());
                for (String metric:normalized.values().keySet()) origins.put(metric,Map.of("batchId",b.id,"rowIndex",index));
                if (normalized.values().containsKey("rto_out_conc") && monitoring.isFreshLiveTarget(b.source,time,b.asOf)) {
                    b.sawFreshLiveTarget=true;
                    b.sawObservedLiveTarget |= !time.isAfter(b.asOf);
                }
                jdbc.update("UPDATE source_reading SET is_current=FALSE WHERE station_id=? AND source_id=? AND event_ts=? AND is_current=TRUE",b.station,b.sourceId,time);
                status="ACCEPTED";
            }
        } catch (IllegalArgumentException ex) {
            status="REJECTED"; issues.add(new ReadingNormalizer.Issue("timestamp","ROW_REJECTED",ex.getMessage()));
        }
        b.issueFields+=issues.size();
        for (var problem:issues) issue(b,index,problem.field(),problem.type(),problem.reason(),raw);
        if (status.equals("ACCEPTED")) {
            b.accepted++;
            if (ref==null) { b.unaligned++; issue(b,index,"timestamp","NOT_ALIGNED","valid raw observation retained; not within 60s of a native reference",raw); }
            else b.references.add(ref);
        } else if (status.equals("QUARANTINED")) b.quarantined++;
        else b.rejected++;
        insert(b,index,raw,time,ref,values,origins,issues,status,duplicate);
    }
    private void insert(Batch b,int index,String raw,OffsetDateTime time,OffsetDateTime ref,
                        Map<String,Double> values,Map<String,Object> origins,List<ReadingNormalizer.Issue> issues,String status,boolean duplicate) {
        jdbc.update("""
                INSERT INTO source_reading(station_id,source_id,source_type,source_group,event_ts,reference_ts,
                    values_json,origins_json,issues_json,raw_payload,row_status,is_current,has_target,batch_id,row_index,is_duplicate)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """,b.station,b.sourceId,b.source,b.group,time,ref,fusion.json(values),fusion.json(origins),fusion.json(issues),
                raw,status,status.equals("ACCEPTED"),values.containsKey("rto_out_conc"),b.id,index,duplicate);
    }
    private void issue(Batch b,int index,String metric,String type,String reason,String raw) {
        jdbc.update("""
                INSERT INTO ingest_issue(station_id,batch_id,row_index,issue_type,reason,payload_json,metric_code)
                VALUES (?,?,?,?,?,?,?)
                """,b.station,b.id,index,type,reason.substring(0,Math.min(512,reason.length())),raw,metric.substring(0,Math.min(64,metric.length())));
        if (b.warnings.size()<50) b.warnings.add("row "+index+" / "+metric+": "+reason);
    }
    private IngestResult finish(Batch b) {
        for (OffsetDateTime reference:b.references) fusion.rebuild(b.station,reference,b.id);
        if (b.sawObservedLiveTarget) alerts.checkCurrentAlert(b.station,b.asOf);
        jdbc.update("""
                UPDATE ingest_batch SET received=?,accepted=?,rejected=?,duplicated=?,quarantined=?,
                    issue_fields=?,unaligned=?,fused_buckets=?,status=? WHERE batch_id=?
                """,b.received,b.accepted,b.rejected,b.duplicated,b.quarantined,b.issueFields,b.unaligned,b.references.size(),
                b.rejected+b.quarantined+b.issueFields+b.unaligned>0?"WITH_ISSUES":"COMPLETED",b.id);
        if (b.sawFreshLiveTarget) monitoring.armIfAbsent(b.station,b.asOf);
        if(b.accepted>0) {
            Map<String,Object> reading=new LinkedHashMap<>(); reading.put("stationId",b.station);
            reading.put("ts",stations.latestObservationTs(b.station)); reading.put("vocs",stations.latestTarget(b.station));
            reading.put("sourceId",b.sourceId); reading.put("sourceType",b.source); reading.put("batchId",b.id);
            reading.put("note","接入批次提交后的最新值；历史导入不代表实时设备观测");
            events.publishEvent(new LiveEvent("sensor.reading",b.station,reading));
        }
        events.publishEvent(new LiveEvent("data.quality",b.station,Map.of("stationId",b.station,"batchId",b.id,
                "received",b.received,"accepted",b.accepted,"rejected",b.rejected,"quarantined",b.quarantined,
                "unaligned",b.unaligned,"issueFields",b.issueFields,"fusedBuckets",b.references.size())));
        return new IngestResult(b.id,b.accepted,b.rejected,b.duplicated,b.quarantined,b.warnings,
                b.received,b.issueFields,b.unaligned,b.references.size(),b.sourceId);
    }
    public Map<String,Object> batch(String id) {
        var rows=jdbc.queryForList("SELECT * FROM ingest_batch WHERE batch_id=?",id);
        if (rows.isEmpty()) throw new ApiException(40403,HttpStatus.NOT_FOUND,"ingest batch not found");
        Map<String,Object> result=new LinkedHashMap<>();
        rows.getFirst().forEach((key,value) -> {
            String[] words=key.toLowerCase(Locale.ROOT).split("_"); StringBuilder name=new StringBuilder(words[0]);
            for (int i=1;i<words.length;i++) name.append(Character.toUpperCase(words[i].charAt(0))).append(words[i].substring(1));
            result.put(name.toString(),value);
        });
        result.put("issues",jdbc.query("SELECT row_index,metric_code,issue_type,reason FROM ingest_issue WHERE batch_id=? ORDER BY id LIMIT 100",
                (rs,n) -> Map.of("rowIndex",rs.getInt(1),"field",Objects.toString(rs.getString(2),"_row"),"type",rs.getString(3),"reason",rs.getString(4)),id));
        return result;
    }
    public record SourceView(long id,String sourceId,String group,OffsetDateTime eventTs,OffsetDateTime referenceTs,
                             String status,boolean current,int rowIndex,String rawPayload,
                             Map<String,Double> values,List<ReadingNormalizer.Issue> issues) { }
    public List<SourceView> rows(String id,int limit) {
        batch(id);
        return jdbc.query("SELECT * FROM source_reading WHERE batch_id=? ORDER BY id LIMIT ?",this::mapSource,id,Math.min(200,Math.max(1,limit)));
    }
    private SourceView mapSource(java.sql.ResultSet rs,int n) throws java.sql.SQLException {
        return new SourceView(rs.getLong("id"),rs.getString("source_id"),rs.getString("source_group"),
                rs.getObject("event_ts",OffsetDateTime.class),rs.getObject("reference_ts",OffsetDateTime.class),
                rs.getString("row_status"),rs.getBoolean("is_current"),rs.getInt("row_index"),rs.getString("raw_payload"),
                fusion.read(rs.getString("values_json"),new TypeReference<>() { }),
                fusion.read(rs.getString("issues_json"),new TypeReference<>() { }));
    }
    public Map<String,Object> trace(String station,OffsetDateTime at) {
        if (!stations.exists(station)) throw new ApiException(40401,HttpStatus.NOT_FOUND,"station not found");
        if (!at.isEqual(FactTime.bucket(at))) throw bad("at must use a native 15-minute boundary");
        var facts=jdbc.queryForList("SELECT * FROM fact_15min WHERE station_id=? AND ts_utc=?",station,at);
        if (facts.isEmpty()) throw new ApiException(40404,HttpStatus.NOT_FOUND,"no fact at this reference time");
        var fact=facts.getFirst(); Map<String,Object> values=new TreeMap<>();
        SeriesService.ALLOWED_METRICS.forEach(metric -> values.put(metric,fact.get(metric)));
        String provenance=jdbc.queryForObject("SELECT provenance_json FROM fact_15min WHERE station_id=? AND ts_utc=?",String.class,station,at);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("stationId",station); result.put("ts",at); result.put("values",values); result.put("quality",fact.get("quality"));
        result.put("maxOffsetSec",fact.get("alignment_offset_sec")); result.put("sourceSkewSec",fact.get("source_skew_sec"));
        result.put("provenance",provenance==null?null:fusion.read(provenance,new TypeReference<Map<String,Object>>() { }));
        result.put("sources",jdbc.query("SELECT * FROM source_reading WHERE station_id=? AND reference_ts=? AND is_current=TRUE ORDER BY id LIMIT 200",this::mapSource,station,at));
        return result;
    }
}
