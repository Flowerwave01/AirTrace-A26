package com.airtrace.common;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

    private final int code;
    private final HttpStatus status;
    private final Object details;

    public ApiException(int code, HttpStatus status, String message) {
        this(code, status, message, null);
    }

    public ApiException(int code, HttpStatus status, String message, Object details) {
        super(message);
        this.code = code;
        this.status = status;
        this.details = details;
    }

    public int code() {
        return code;
    }

    public HttpStatus status() {
        return status;
    }

    public Object details() {
        return details;
    }
}
