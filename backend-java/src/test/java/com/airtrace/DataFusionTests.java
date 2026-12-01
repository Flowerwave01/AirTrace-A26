package com.airtrace;

import com.airtrace.fact.*;
import com.airtrace.forecast.PythonForecastClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.nio.charset.*;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:fusion;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa","spring.datasource.password="})
@AutoConfigureMockMvc
class DataFusionTests {
    static final OffsetDateTime T=OffsetDateTime.parse("2026-11-01T00:00:00Z");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean Clock clock;
    @MockitoBean PythonForecastClient python;

    @BeforeEach void clear() {
        for(String table:List.of("station_monitor","alert_action","alert_event","forecast_run","ingest_issue","source_reading","ingest_batch","fact_15min")) jdbc.update("DELETE FROM "+table);
        when(clock.instant()).thenReturn(T.plusMinutes(2).toInstant()); when(clock.getZone()).thenReturn(ZoneOffset.UTC);
    }
    Map<String,Object> values(OffsetDateTime t,String group) {
        Map<String,Object> row=new LinkedHashMap<>(); row.put("timestamp",t.toString());
        for(String key:SeriesService.ALLOWED_METRICS) if(group.equals("GENERAL") || group.equals(ReadingNormalizer.groupFor(key)))
            row.put(key,key.contains("pressure")?101.3:key.equals("rto_out_conc")?46.0:50.0);
        return row;
    }
    JsonNode response(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,int status) throws Exception {
        var result=mvc.perform(builder).andReturn();
        assertThat(result.getResponse().getStatus()).as(result.getResponse().getContentAsString()).isEqualTo(status);
        return mapper.readTree(result.getResponse().getContentAsString()).path("data");
    }
    JsonNode ingest(String id,String group,List<Map<String,Object>> rows) throws Exception {
        return response(post("/api/v1/ingest/readings").contentType("application/json")
                .content(mapper.writeValueAsBytes(Map.of("stationId","A01","sourceId",id,"sourceGroup",group,"readings",rows))),200);
    }
    JsonNode getData(String path,int status) throws Exception { return response(get("/api/v1"+path),status); }
    JsonNode upload(String name,byte[] bytes,String source,String group,String encoding,int status) throws Exception {
        return response(multipart("/api/v1/ingest/files").file(new MockMultipartFile("file",name,"text/csv",bytes))
                .param("stationId","A01").param("sourceId",source).param("sourceGroup",group).param("encoding",encoding),status);
    }
    JsonNode trace(OffsetDateTime t) throws Exception { return getData("/stations/A01/fusion?at="+t,200); }

    @Test void independentWeatherDoesNotRequireConcentration() throws Exception {
        var result=ingest("weather","WEATHER",List.of(values(T,"WEATHER")));
        assertThat(result.path("accepted").asInt()).isEqualTo(1);
        assertThat(trace(T).path("values").path("rto_out_conc").isNull()).isTrue();
        assertThat(trace(T).path("quality").asText()).isEqualTo("MISSING");
        getData("/stations/A01/forecast",422);
    }
    @Test void jsonCsvJsonMergeAndPreservePerFieldSources() throws Exception {
        ingest("gas","GAS",List.of(values(T,"GAS")));
        Map<String,Object> equipment=values(T.plusSeconds(20),"EQUIPMENT");
        String header=String.join(",",equipment.keySet());
        String body=equipment.values().stream().map(Object::toString).collect(java.util.stream.Collectors.joining(","));
        var batch=upload("equipment.csv",(header+"\r\n"+body+"\r\n").getBytes(StandardCharsets.UTF_8),"equipment","EQUIPMENT","UTF-8",200);
        ingest("weather","WEATHER",List.of(values(T.plusSeconds(40),"WEATHER")));
        var trace=trace(T);
        assertThat(trace.path("quality").asText()).isEqualTo("VALID");
        assertThat(trace.path("maxOffsetSec").asDouble()).isEqualTo(40);
        assertThat(trace.path("sourceSkewSec").asDouble()).isEqualTo(40);
        var fields=trace.path("provenance").path("fields");
        assertThat(fields.path("rto_out_conc").path("sourceId").asText()).isEqualTo("gas");
        assertThat(fields.path("combustion_temp").path("sourceId").asText()).isEqualTo("equipment");
        assertThat(fields.path("ambient_temp").path("sourceId").asText()).isEqualTo("weather");
        var quality=getData("/data-quality/summary?from="+T+"&to="+T,200);
        assertThat(quality.path("completeness").asDouble()).isEqualTo(100);
        assertThat(quality.path("bySource").size()).isEqualTo(3);
        var details=getData("/ingest/batches/"+batch.path("batchId").asText(),200);
        assertThat(details.path("fileName").asText()).isEqualTo("equipment.csv");
        assertThat(getData("/ingest/batches/"+batch.path("batchId").asText()+"/rows",200).get(0).path("rawPayload").asText()).contains(T.plusSeconds(20).toString());
    }
    @Test void aliasesEpochAndDeclaredUnitsUseSameNormalization() throws Exception {
        Map<String,Object> row=new LinkedHashMap<>();
        row.put("采集时间",T.toInstant().toEpochMilli()); row.put("环境温度",23);
        row.put("ambient_pressure[Pa]",101300); row.put("环境湿度",65);
        ingest("weather","WEATHER",List.of(row));
        assertThat(trace(T).path("values").path("ambient_pressure").asDouble()).isEqualTo(101.3);
        row.put("采集时间",T.toEpochSecond());
        assertThat(ingest("weather","WEATHER",List.of(row)).path("duplicated").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fact_15min",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ingest_issue WHERE issue_type='SOURCE_CONFLICT'",Integer.class)).isZero();
    }
    @Test void duplicateRevisionsKeepRawEvidenceAndDoNotEraseOtherFields() throws Exception {
        ingest("whole","GENERAL",List.of(values(T,"GENERAL")));
        var second=ingest("whole","GENERAL",List.of(Map.of("timestamp",T.toString(),"rto_out_conc",47)));
        assertThat(second.path("duplicated").asInt()).isEqualTo(1);
        assertThat(trace(T).path("quality").asText()).isEqualTo("VALID");
        assertThat(trace(T).path("values").path("ambient_temp").asDouble()).isEqualTo(50);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM source_reading",Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM source_reading WHERE is_current=TRUE",Integer.class)).isEqualTo(1);
        var origin=trace(T).path("provenance").path("fields").path("ambient_temp").path("origin");
        assertThat(origin.path("batchId").asText()).isNotEqualTo(second.path("batchId").asText());
    }
    @Test void primarySourceWinsConflictIndependentOfArrivalOrder() throws Exception {
        Map<String,Object> fallback=values(T,"GENERAL"); fallback.put("rto_out_conc",199);
        ingest("gas","GAS",List.of(values(T.plusSeconds(20),"GAS")));
        ingest("fallback","GENERAL",List.of(fallback));
        assertThat(trace(T).path("values").path("rto_out_conc").asDouble()).isEqualTo(46);
        assertThat(trace(T).path("provenance").path("conflicts").isEmpty()).isFalse();
        ingest("gas","GAS",List.of(values(T.plusSeconds(20),"GAS")));
        assertThat(trace(T).path("values").path("rto_out_conc").asDouble()).isEqualTo(46);
    }
    @Test void combinedSourceSkewOver60IsNotSilentlyFused() throws Exception {
        ingest("weather","WEATHER",List.of(values(T.minusSeconds(50),"WEATHER")));
        ingest("equipment","EQUIPMENT",List.of(values(T,"EQUIPMENT")));
        ingest("gas","GAS",List.of(values(T.plusSeconds(50),"GAS")));
        var fact=trace(T);
        assertThat(fact.path("quality").asText()).isEqualTo("MISSING");
        assertThat(fact.path("values").path("ambient_temp").isNull()).isTrue();
        assertThat(fact.path("sourceSkewSec").asDouble()).isLessThanOrEqualTo(60);
        assertThat(fact.path("sources").size()).isEqualTo(3);
    }
    @Test void oneMinuteSamplesAreRetainedAndNotCountedAsDuplicates() throws Exception {
        var second=values(T.plusMinutes(1),"GAS"); second.put("rto_out_conc",47);
        var result=ingest("gas","GAS",List.of(values(T,"GAS"),second,values(T.plusMinutes(2),"GAS")));
        assertThat(result.path("accepted").asInt()).isEqualTo(3);
        assertThat(result.path("duplicated").asInt()).isZero();
        assertThat(result.path("unaligned").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM source_reading",Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fact_15min",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ingest_issue WHERE issue_type='SOURCE_CONFLICT'",Integer.class)).isZero();
    }
    @Test void badFieldsAreIsolatedAndUnknownFieldsRemainInRaw() throws Exception {
        var row=new LinkedHashMap<String,Object>(); row.put("timestamp",T.toString());
        row.put("rto_out_conc",201); row.put("ambient_temp",23); row.put("vendor_extra","retain me");
        var result=ingest("mixed","GENERAL",List.of(row));
        assertThat(result.path("accepted").asInt()).isEqualTo(1);
        assertThat(result.path("issueFields").asInt()).isEqualTo(2);
        assertThat(trace(T).path("values").path("rto_out_conc").isNull()).isTrue();
        var rows=getData("/ingest/batches/"+result.path("batchId").asText()+"/rows",200);
        assertThat(rows.get(0).path("rawPayload").asText()).contains("201","vendor_extra","retain me");
    }
    @Test void csvSupportsBomQuotesNewlinesAndGb18030() throws Exception {
        String csv="\uFEFF采集时间,环境温度,note\r\n"+T+",23,\"quoted, text\nsecond \"\"line\"\"\"\r\n";
        var first=upload("weather.csv",csv.getBytes(StandardCharsets.UTF_8),"weather","WEATHER","UTF-8",200);
        assertThat(first.path("accepted").asInt()).isEqualTo(1);
        var second=upload("weather.csv",("采集时间,环境湿度\n"+T+",65\n").getBytes(Charset.forName("GB18030")),"weather","WEATHER","GB18030",200);
        assertThat(second.path("duplicated").asInt()).isEqualTo(1);
        assertThat(trace(T).path("values").path("ambient_humidity").asDouble()).isEqualTo(65);
    }
    @Test void csvBadRowsContinueButStructuralErrorRollsBackWholeFile() throws Exception {
        var result=upload("gas.csv",("timestamp,rto_out_conc\n"+T+",46\nnot-time,47\n"+T.plusMinutes(15)+",201\n").getBytes(StandardCharsets.UTF_8),"gas","GAS","UTF-8",200);
        assertThat(result.path("accepted").asInt()).isEqualTo(1);
        assertThat(result.path("rejected").asInt()).isEqualTo(1);
        assertThat(result.path("quarantined").asInt()).isEqualTo(1);
        upload("bad.csv",("timestamp,rto_out_conc\n"+T.plusDays(1)+",46\n\"broken").getBytes(StandardCharsets.UTF_8),"other","GAS","UTF-8",400);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ingest_batch",Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM source_reading",Integer.class)).isEqualTo(3);
    }
    @ParameterizedTest
    @ValueSource(strings={"xlsx","xls"})
    void excelUsesSharedFusionAndKeepsWorksheetAndRowNumber(String extension) throws Exception {
        ingest("gas","GAS",List.of(values(T,"GAS")));
        ingest("equipment","EQUIPMENT",List.of(values(T.plusSeconds(20),"EQUIPMENT")));
        byte[] bytes;
        try (Workbook book=extension.equals("xlsx")?new XSSFWorkbook():new HSSFWorkbook()) {
            var sheet=book.createSheet("气象数据");
            var header=sheet.createRow(1);
            String[] columns={"采集时间","环境温度","环境湿度","ambient_pressure[Pa]"};
            for (int i=0;i<columns.length;i++) header.createCell(i).setCellValue(columns[i]);
            var dateStyle=book.createCellStyle();
            dateStyle.setDataFormat(book.createDataFormat().getFormat("yyyy-mm-dd hh:mm:ss"));
            var row=sheet.createRow(3);
            var date=row.createCell(0);
            date.setCellValue(T.atZoneSameInstant(ZoneId.of("Asia/Shanghai")).toLocalDateTime().plusSeconds(40));
            date.setCellStyle(dateStyle);
            row.createCell(1).setCellValue(23.12);
            row.createCell(2).setCellValue(65.5);
            row.createCell(3).setCellValue(101300);
            var formula=sheet.createRow(4);
            formula.createCell(0).setCellValue(T.plusMinutes(15).toString());
            formula.createCell(1).setCellFormula("10+20");
            var badTime=sheet.createRow(5);
            badTime.createCell(0).setCellValue("not-a-time");
            badTime.createCell(1).setCellValue(24);
            book.createSheet("其他").createRow(0).createCell(0).setCellValue("ignored");
            bytes=workbookBytes(book);
        }
        var uploaded=upload("weather."+extension,bytes,"weather","WEATHER","UTF-8",200);
        assertThat(uploaded.path("received").asInt()).isEqualTo(3);
        assertThat(uploaded.path("accepted").asInt()).isEqualTo(1);
        assertThat(uploaded.path("rejected").asInt()).isEqualTo(1);
        assertThat(uploaded.path("quarantined").asInt()).isEqualTo(1);
        assertThat(getData("/ingest/capabilities",200).path("excel").asText()).isEqualTo("IMPLEMENTED");
        String path="/ingest/batches/"+uploaded.path("batchId").asText();
        assertThat(getData(path,200).path("sourceType").asText()).isEqualTo("EXCEL_REPORT");
        var rows=getData(path+"/rows",200);
        assertThat(rows.get(0).path("rowIndex").asInt()).isEqualTo(4);
        assertThat(mapper.readTree(rows.get(0).path("rawPayload").asText()).path("sheet").asText()).isEqualTo("气象数据");
        assertThat(rows.get(1).path("rawPayload").asText()).contains("=10+20");
        var fused=trace(T);
        assertThat(fused.path("quality").asText()).isEqualTo("VALID");
        assertThat(fused.path("sourceSkewSec").asDouble()).isEqualTo(40);
        assertThat(fused.path("values").path("ambient_pressure").asDouble()).isEqualTo(101.3);
        assertThat(fused.path("provenance").path("fields").path("ambient_pressure").path("sourceId").asText()).isEqualTo("weather");
        assertThat(upload("weather."+extension,bytes,"weather","WEATHER","UTF-8",200)
                .path("duplicated").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fact_15min",Integer.class)).isEqualTo(1);
    }
    @Test void excelHistoricalConcentrationDoesNotArmMonitoring() throws Exception {
        try (var book=new XSSFWorkbook()) {
            var sheet=book.createSheet("浓度");
            var header=sheet.createRow(0);
            header.createCell(0).setCellValue("timestamp");
            header.createCell(1).setCellValue("rto_out_conc");
            var row=sheet.createRow(1);
            row.createCell(0).setCellValue(T.toString());
            row.createCell(1).setCellValue(105);
            assertThat(upload("gas.xlsx",workbookBytes(book),"gas","GAS","UTF-8",200)
                    .path("accepted").asInt()).isEqualTo(1);
            assertThat(trace(T).path("values").path("rto_out_conc").asDouble()).isEqualTo(105);
            assertThat(getData("/alerts?status=OPEN",200).isEmpty()).isTrue();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM station_monitor",Integer.class)).isZero();
        }
    }
    @Test void invalidExcelDoesNotLeavePartialBatch() throws Exception {
        upload("weather.xlsx",new byte[]{1,2,3},"weather","WEATHER","UTF-8",400);
        try (var book=new XSSFWorkbook()) {
            var sheet=book.createSheet("气象数据");
            var header=sheet.createRow(0);
            header.createCell(0).setCellValue("other");
            header.createCell(1).setCellValue("ambient_temp");
            upload("bad-header.xlsx",workbookBytes(book),"weather","WEATHER","UTF-8",400);
            header.getCell(0).setCellValue("timestamp");
            var row=sheet.createRow(1);
            row.createCell(0).setCellValue(T.toString());
            row.createCell(1).setCellValue(23);
            sheet.createRow(2).createCell(2).setCellValue(65);
            upload("bad-layout.xlsx",workbookBytes(book),"weather","WEATHER","UTF-8",400);
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ingest_batch",Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM source_reading",Integer.class)).isZero();
    }
    private byte[] workbookBytes(Workbook book) throws Exception {
        var output=new ByteArrayOutputStream();
        book.write(output);
        return output.toByteArray();
    }
    @Test void historicalQualityRangeRejectsInvalidWindow() throws Exception {
        var old=T.minusDays(100); ingest("whole","GENERAL",List.of(values(old,"GENERAL")));
        assertThat(getData("/data-quality/summary?from="+old+"&to="+old,200).path("completeness").asDouble()).isEqualTo(100);
        assertThat(getData("/data-quality/summary",200).path("completeness").asDouble()).isZero();
        getData("/data-quality/summary?from="+old,400);
        getData("/data-quality/summary?from="+old.plusMinutes(1)+"&to="+old.plusMinutes(15),400);
    }
    @Test void rawOffBoundaryTargetCanTriggerCurrentAlert() throws Exception {
        var result=ingest("gas","GAS",List.of(Map.of("timestamp",T.plusMinutes(2).toString(),"rto_out_conc",103.52)));
        assertThat(result.path("unaligned").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fact_15min",Integer.class)).isZero();
        assertThat(getData("/alerts?status=OPEN",200).get(0).path("ruleCode").asText()).isEqualTo("R1_CURRENT");
        assertThat(getData("/stations",200).get(0).path("latestVocs").asDouble()).isEqualTo(103.52);
    }
    @Test void legacyValuesSurviveWithoutInventedProvenance() throws Exception {
        jdbc.update("INSERT INTO fact_15min(station_id,ts_utc,rto_out_conc,ambient_temp,quality) VALUES ('A01',?,46,23,'VALID')",T);
        ingest("weather","WEATHER",List.of(Map.of("timestamp",T.toString(),"ambient_temp",24)));
        var result=trace(T);
        assertThat(result.path("values").path("rto_out_conc").asDouble()).isEqualTo(46);
        assertThat(result.path("values").path("ambient_temp").asDouble()).isEqualTo(24);
        assertThat(result.path("provenance").path("fields").path("rto_out_conc").path("status").asText()).isEqualTo("LEGACY_UNVERIFIED");
        assertThat(result.path("quality").asText()).isEqualTo("MISSING");
        assertThat(result.path("maxOffsetSec").isNull()).isTrue();
    }
    @Test void invalidCalendarAndUnknownUnitAreNotSilentlyNormalized() throws Exception {
        var badUnit=response(post("/api/v1/ingest/readings").contentType("application/json")
                .content(mapper.writeValueAsBytes(Map.of("stationId","A01","sourceId","gas","units",Map.of("rto_out_conc","ppm"),
                        "readings",List.of(Map.of("timestamp",T.toInstant().toEpochMilli()*1.0,"rto_out_conc",100))))),200);
        assertThat(badUnit.path("quarantined").asInt()).isEqualTo(1);
        var invalidDate=ingest("gas","GAS",List.of(Map.of("timestamp","2026-02-30 12:00:00","rto_out_conc",46)));
        assertThat(invalidDate.path("rejected").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM fact_15min",Integer.class)).isZero();
    }
}
