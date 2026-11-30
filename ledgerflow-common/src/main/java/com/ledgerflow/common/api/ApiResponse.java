package com.ledgerflow.common.api;

import com.ledgerflow.common.trace.TraceContext;
import java.time.Instant;

public record ApiResponse<T>(
        int code,
        String message,
        T data,
        Instant timestamp,
        String requestId
) {
    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(0, "success", data, Instant.now(), TraceContext.get());
    }

    public static <T> ApiResponse<T> error(int code, String message) {
        return new ApiResponse<>(code, message, null, Instant.now(), TraceContext.get());
    }

    public static <T> ApiResponse<T> error(ErrorCode code) {
        return error(code.getCode(), code.getMessage());
    }
}
