package com.airtrace.fact;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaError;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Component;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Read the first worksheet and retain Excel row numbers for provenance. */
@Component
public final class ExcelFileParser implements TabularFileParser {
    static final int MAX_FILE_MB = 10;
    static final int MAX_ROWS = 20_000;
    private static final int MAX_COLUMNS = 100;

    private final ReadingNormalizer normalizer;
    private final ObjectMapper mapper;

    public ExcelFileParser(ReadingNormalizer normalizer, ObjectMapper mapper) {
        this.normalizer = normalizer;
        this.mapper = mapper;
    }

    @Override
    public void parse(InputStream input, Charset encoding, Consumer<Row> consumer) throws IOException {
        try (Workbook book = open(input)) {
            if (book.getNumberOfSheets() == 0) throw new IOException("Excel workbook has no worksheets");
            var sheet = book.getSheetAt(0);
            List<String> headers = null;
            int count = 0;
            for (var row : sheet) {
                if (row.getPhysicalNumberOfCells() == 0) continue;
                int width = 0;
                for (Cell cell : row) {
                    if (hasValue(cell)) width = cell.getColumnIndex() + 1;
                }
                if (width == 0) continue;
                if (headers == null) {
                    headers = headers(row, width);
                    continue;
                }
                int rowNumber = row.getRowNum() + 1;
                if (width > headers.size()) throw new IOException("Excel row " + rowNumber + " has data outside the header");
                if (++count > MAX_ROWS) throw new IOException("Excel limit is " + MAX_ROWS + " data rows");
                Map<String, Object> fields = new LinkedHashMap<>();
                for (int i = 0; i < headers.size(); i++) {
                    String header = headers.get(i);
                    fields.put(header, readCell(row.getCell(i), isTimestamp(header)));
                }
                String raw = mapper.writeValueAsString(Map.of("sheet", sheet.getSheetName(), "cells", fields));
                consumer.accept(new Row(rowNumber, fields, raw));
            }
            if (headers == null) throw new IOException("Excel first worksheet is empty");
        }
    }

    private Workbook open(InputStream input) throws IOException {
        try {
            return WorkbookFactory.create(new BufferedInputStream(input));
        } catch (IOException | RuntimeException ex) {
            throw new IOException("expected a readable, unencrypted .xls or .xlsx workbook", ex);
        }
    }

    private List<String> headers(org.apache.poi.ss.usermodel.Row row, int width) throws IOException {
        if (width > MAX_COLUMNS) throw new IOException("Excel limit is " + MAX_COLUMNS + " columns");
        var headers = new ArrayList<String>(width);
        var unique = new HashSet<String>();
        for (int i = 0; i < width; i++) {
            Cell cell = row.getCell(i);
            String name = cell != null && cell.getCellType() == CellType.STRING ? cell.getStringCellValue().strip() : "";
            if (name.isBlank() || !unique.add(name.toLowerCase(Locale.ROOT))) {
                throw new IOException("Excel headers must be nonempty, unique text");
            }
            headers.add(name);
        }
        if (headers.stream().noneMatch(this::isTimestamp)) throw new IOException("Excel timestamp column required");
        return headers;
    }

    private boolean isTimestamp(String header) {
        return "timestamp".equals(normalizer.canonical(header));
    }

    private boolean hasValue(Cell cell) {
        return cell.getCellType() != CellType.BLANK &&
                (cell.getCellType() != CellType.STRING || !cell.getStringCellValue().isBlank());
    }

    private Object readCell(Cell cell, boolean timestamp) {
        if (cell == null) return null;
        return switch (cell.getCellType()) {
            case STRING -> cell.getStringCellValue();
            case NUMERIC -> timestamp && DateUtil.isCellDateFormatted(cell)
                    ? cell.getLocalDateTimeCellValue().toString() : cell.getNumericCellValue();
            case BOOLEAN -> cell.getBooleanCellValue();
            case ERROR -> FormulaError.forInt(cell.getErrorCellValue()).getString();
            case FORMULA -> "=" + cell.getCellFormula();
            default -> null;
        };
    }
}
