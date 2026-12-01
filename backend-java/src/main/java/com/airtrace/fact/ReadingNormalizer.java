package com.airtrace.fact;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** JSON, CSV and Excel share this normalization path. No interpolation or clipping. */
@Component
public class ReadingNormalizer {
    public static final Set<String> GAS = Set.of("rto_out_conc", "rto_in_conc", "coating_conc", "concentrated_conc");
    private final Rules rules;
    public ReadingNormalizer(ObjectMapper mapper) throws java.io.IOException {
        try (var input = new ClassPathResource("fusion-rules.json").getInputStream()) {
            rules = mapper.readValue(input, Rules.class);
        }
    }
    public record Rules(Map<String,String> aliases, Map<String,List<Double>> ranges, String note) { }
    public record Issue(String field, String type, String reason) { }
    public record Normalized(OffsetDateTime time, Map<String,Double> values, List<Issue> issues) { }

    public static String groupFor(String metric) {
        return GAS.contains(metric) ? "GAS" : metric.startsWith("ambient_") ? "WEATHER" : "EQUIPMENT";
    }
    public static boolean different(double a,double b) {
        return Math.abs(a-b)>Math.max(1e-9,Math.max(Math.abs(a),Math.abs(b))*1e-9);
    }
    public String canonical(String raw) {
        String key = raw.replace("\uFEFF", "").strip().toLowerCase(Locale.ROOT).replace(' ', '_');
        return rules.aliases().getOrDefault(key, key);
    }
    public Normalized normalize(Map<String,Object> raw, Map<String,String> declaredUnits, String station) {
        OffsetDateTime time = null;
        Map<String,Double> values = new LinkedHashMap<>();
        List<Issue> issues = new ArrayList<>();
        Set<String> conflicted = new HashSet<>();
        Map<String,String> units = new HashMap<>();
        if (raw.containsKey("units") && !(raw.get("units") instanceof Map<?,?>)) {
            throw new IllegalArgumentException("row units must be an object mapping fields to units");
        }
        if (declaredUnits != null) declaredUnits.forEach((k,v) -> units.put(canonical(k), v));
        if (raw.get("units") instanceof Map<?,?> local) {
            local.forEach((k,v) -> units.put(canonical(k.toString()), Objects.toString(v, "")));
        }
        for (var entry : raw.entrySet()) {
            String key = canonical(entry.getKey());
            String headerUnit = null;
            int open = key.indexOf('[');
            if (open > 0 && key.endsWith("]")) {
                headerUnit = key.substring(open + 1, key.length() - 1);
                key = canonical(key.substring(0, open));
            } else if (key.endsWith("_pa") && key.contains("pressure")) {
                key = canonical(key.substring(0, key.length() - 3)); headerUnit = "Pa";
            }
            if (key.equals("units")) continue;
            if (key.equals("station_id") || key.equals("stationid")) {
                if (!station.equals(Objects.toString(entry.getValue(), ""))) {
                    throw new IllegalArgumentException("row station does not match request station");
                }
                continue;
            }
            if (key.equals("__csv_error")) throw new IllegalArgumentException(entry.getValue().toString());
            if (key.equals("timestamp")) {
                OffsetDateTime parsed = parseTime(entry.getValue());
                if (time != null && !time.isEqual(parsed)) throw new IllegalArgumentException("conflicting timestamp fields");
                time = parsed;
                continue;
            }
            if (!SeriesService.ALLOWED_METRICS.contains(key)) {
                issues.add(new Issue(key, "UNKNOWN_FIELD", "field retained in raw payload but not mapped"));
                continue;
            }
            Object input = entry.getValue();
            if (input == null || input.toString().isBlank()) continue;
            try {
                double value = Double.parseDouble(input.toString().strip());
                if (!Double.isFinite(value)) throw new IllegalArgumentException("value must be finite");
                if (headerUnit != null && units.containsKey(key) && !headerUnit.equalsIgnoreCase(units.get(key))) {
                    throw new IllegalArgumentException("conflicting units in field header and units map");
                }
                value = convert(key, value, headerUnit == null ? units.get(key) : headerUnit);
                List<Double> range = rules.ranges().get(key);
                if (range != null && (value < range.get(0) || value > range.get(1))) {
                    throw new IllegalArgumentException("outside configured demo range " + range);
                }
                if (conflicted.contains(key)) continue;
                if (values.containsKey(key) && different(values.get(key),value)) {
                    values.remove(key); conflicted.add(key);
                    issues.add(new Issue(key, "FIELD_CONFLICT", "two input aliases provide different values"));
                } else values.put(key, value);
            } catch (IllegalArgumentException ex) {
                issues.add(new Issue(key, "INVALID_FIELD", ex.getMessage()));
            }
        }
        if (time == null) throw new IllegalArgumentException("timestamp is required");
        return new Normalized(time, values, issues);
    }
    private double convert(String metric, double value, String supplied) {
        if (supplied == null || supplied.isBlank()) return value;
        String unit = supplied.strip().toLowerCase(Locale.ROOT).replace("³", "3").replace(" ", "");
        if (metric.contains("pressure")) {
            return switch (unit) { case "pa" -> value / 1000; case "kpa" -> value;
                default -> throw new IllegalArgumentException("pressure unit must be Pa or kPa"); };
        }
        if (metric.endsWith("temp")) {
            return switch (unit) { case "°c", "c", "℃" -> value; case "k" -> value - 273.15;
                default -> throw new IllegalArgumentException("temperature unit must be C or K"); };
        }
        if (metric.contains("humid") && Set.of("%", "percent").contains(unit)) return value;
        if (GAS.contains(metric) && Set.of("mg/m3", "mg/m^3").contains(unit)) return value;
        if (metric.endsWith("flow") && unit.equals("m3/h")) return value;
        if (metric.endsWith("power") && unit.equals("kw")) return value;
        if (metric.equals("rotor_speed") && Set.of("r/min", "rpm").contains(unit)) return value;
        throw new IllegalArgumentException("unsupported/unknown unit; no implicit conversion: " + supplied);
    }
    public static OffsetDateTime parseTime(Object raw) {
        if (raw == null || raw.toString().isBlank()) throw new IllegalArgumentException("timestamp is required");
        String text = raw.toString().strip();
        try {
            // Epoch seconds/milliseconds are absolute UTC, including numeric strings from CSV.
            if (raw instanceof Number || text.matches("-?\\d{1,13}")) {
                long epoch;
                try { epoch = new java.math.BigDecimal(text).longValueExact(); }
                catch (ArithmeticException ex) { throw new IllegalArgumentException("epoch time must be an integer in seconds or milliseconds"); }
                return (Math.abs(epoch) >= 100_000_000_000L ? Instant.ofEpochMilli(epoch) : Instant.ofEpochSecond(epoch))
                        .atOffset(ZoneOffset.UTC);
            }
            try { return OffsetDateTime.parse(text).withOffsetSameInstant(ZoneOffset.UTC); }
            catch (java.time.format.DateTimeParseException ignored) { }
            LocalDateTime date = text.contains("T") ? LocalDateTime.parse(text)
                    : LocalDateTime.parse(text, DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")
                    .withResolverStyle(java.time.format.ResolverStyle.STRICT));
            return date.atZone(ZoneId.of("Asia/Shanghai")).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
        } catch (java.time.DateTimeException | NumberFormatException ex) {
            throw new IllegalArgumentException("invalid timestamp: " + text);
        }
    }
}
