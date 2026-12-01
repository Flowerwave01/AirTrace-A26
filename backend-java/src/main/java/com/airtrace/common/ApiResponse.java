package com.airtrace.common;

import org.slf4j.MDC;

public record ApiResponse<T>(int code, String message, String traceId, T data) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(0, "ok", currentTraceId(), data);
    }

    public static <T> ApiResponse<T> error(int code, String message) {
        return new ApiResponse<>(code, message, currentTraceId(), null);
    }

    public static <T> ApiResponse<T> error(int code, String message, T data) {
        return new ApiResponse<>(code, message, currentTraceId(), data);
    }

    private static String currentTraceId() {
        String value = MDC.get("traceId");
        return value == null ? "" : value;
    }
}
