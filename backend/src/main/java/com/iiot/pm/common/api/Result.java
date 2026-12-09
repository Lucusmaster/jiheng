package com.iiot.pm.common.api;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class Result<T> {
    private int code;
    private String message;
    private T data;
    private long timestamp;

    public static <T> Result<T> ok(T data) {
        return new Result<>(200, "OK", data, Instant.now().toEpochMilli());
    }

    public static <T> Result<T> ok(String message, T data) {
        return new Result<>(200, message, data, Instant.now().toEpochMilli());
    }

    public static Result<Void> ok() {
        return new Result<>(200, "OK", null, Instant.now().toEpochMilli());
    }

    public static <T> Result<T> fail(int code, String message) {
        return new Result<>(code, message, null, Instant.now().toEpochMilli());
    }
}
