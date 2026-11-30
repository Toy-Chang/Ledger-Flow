package com.ledgerflow.common.trace;

import java.util.UUID;
import org.slf4j.MDC;

/**
 * Trace id carried in the HTTP header {@code X-Request-Id}, the logging MDC key {@code requestId}
 * and the RocketMQ user property {@code traceId}. It is unrelated to the business idempotency key
 * {@code requestId} in request bodies.
 */
public final class TraceContext {
    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";
    public static final String MESSAGE_PROPERTY = "traceId";

    private TraceContext() {
    }

    public static String get() {
        return MDC.get(MDC_KEY);
    }

    public static String getOrCreate() {
        String current = get();
        return current == null ? newId() : current;
    }

    public static void set(String traceId) {
        MDC.put(MDC_KEY, traceId == null || traceId.isBlank() ? newId() : traceId);
    }

    public static void clear() {
        MDC.remove(MDC_KEY);
    }

    public static String newId() {
        return UUID.randomUUID().toString();
    }
}
