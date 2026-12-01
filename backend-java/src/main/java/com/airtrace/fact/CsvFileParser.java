package com.airtrace.fact;

import java.io.*;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.util.*;
import java.util.function.Consumer;

/** Streaming CSV adapter: quoted commas/newlines, doubled quotes, UTF-8 BOM and CRLF. */
public final class CsvFileParser implements TabularFileParser {
    public void parse(InputStream input, Charset encoding, Consumer<Row> consumer) throws IOException {
        try (var reader = new PushbackReader(new InputStreamReader(input, encoding.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)), 1)) {
            List<String> headers = null;
            List<String> cells = new ArrayList<>();
            StringBuilder cell = new StringBuilder(), raw = new StringBuilder();
            boolean quoted = false, closedQuote = false;
            int rowIndex = 1, ch;
            while ((ch = reader.read()) != -1) {
                char c = (char) ch;
                if (rowIndex == 1 && headers == null && raw.isEmpty() && cell.isEmpty() && c == '\uFEFF') continue;
                raw.append(c);
                if (quoted) {
                    if (c == '"') {
                        int next = reader.read();
                        if (next == '"') { raw.append('"'); cell.append('"'); }
                        else { quoted = false; closedQuote = true; if (next != -1) reader.unread(next); }
                    } else cell.append(c);
                    continue;
                }
                if (c == '"') {
                    if (!cell.isEmpty() || closedQuote) throw new IllegalArgumentException("invalid CSV quote at record " + rowIndex);
                    quoted = true;
                } else if (c == ',' || c == '\n' || c == '\r') {
                    cells.add(cell.toString()); cell.setLength(0); closedQuote = false;
                    if (c == ',') continue;
                    if (c == '\r') {
                        int next = reader.read();
                        if (next == '\n') raw.append('\n'); else if (next != -1) reader.unread(next);
                    }
                    headers = emit(headers, cells, raw.toString(), rowIndex++, consumer);
                    cells.clear(); raw.setLength(0);
                } else {
                    if (closedQuote) throw new IllegalArgumentException("characters after CSV closing quote at record " + rowIndex);
                    cell.append(c);
                }
            }
            if (quoted) throw new IllegalArgumentException("unterminated CSV quoted field");
            if (!raw.isEmpty() || !cells.isEmpty() || !cell.isEmpty()) {
                cells.add(cell.toString()); headers = emit(headers, cells, raw.toString(), rowIndex, consumer);
            }
            if (headers == null) throw new IllegalArgumentException("CSV is empty");
        }
    }
    private List<String> emit(List<String> headers, List<String> cells, String raw, int index, Consumer<Row> consumer) {
        if (cells.size() == 1 && cells.getFirst().isBlank()) return headers;
        if (headers == null) {
            List<String> result = cells.stream().map(String::strip).toList();
            if (result.stream().anyMatch(String::isBlank) || new HashSet<>(result).size() != result.size()) {
                throw new IllegalArgumentException("CSV headers must be nonempty and unique");
            }
            if (result.size() > 100) throw new IllegalArgumentException("CSV has too many columns");
            if (result.stream().noneMatch(k -> Set.of("timestamp", "time", "datetime", "采集时间", "时间")
                    .contains(k.toLowerCase(Locale.ROOT)))) throw new IllegalArgumentException("CSV timestamp column required");
            return result;
        }
        Map<String,Object> fields = new LinkedHashMap<>();
        if (cells.size() != headers.size()) fields.put("__csv_error", "CSV column count differs from header");
        for (int i = 0; i < Math.min(headers.size(), cells.size()); i++) fields.put(headers.get(i), cells.get(i));
        consumer.accept(new Row(index, fields, raw));
        return headers;
    }
}
