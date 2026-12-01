package com.airtrace.fact;

import java.io.*;
import java.nio.charset.Charset;
import java.util.Map;
import java.util.function.Consumer;

public interface TabularFileParser {
    record Row(int index, Map<String,Object> fields, String raw) { }
    void parse(InputStream input, Charset encoding, Consumer<Row> consumer) throws IOException;
}
