package com.activityassistant.support;

/** Carries the request trace ID from the servlet filter to services on the same thread. */
public final class TraceContext {
    public static final String REQUEST_ATTRIBUTE = "activity.traceId";
    private static final ThreadLocal<String> CURRENT = new ThreadLocal<>();

    private TraceContext() {}

    public static void begin(String traceId) {
        CURRENT.set(traceId);
    }

    public static String current() {
        return CURRENT.get();
    }

    public static void end() {
        CURRENT.remove();
    }
}
