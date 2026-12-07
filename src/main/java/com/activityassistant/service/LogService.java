package com.activityassistant.service;

import com.activityassistant.mapper.LogMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** Writes observability records and exposes manager-facing log queries. */
@Service
//写入和查询日志
public class LogService {
    private static final Logger log = LoggerFactory.getLogger(LogService.class);
    private final LogMapper mapper;

    public LogService(LogMapper mapper) {
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordOperation(String traceId, String organizationId, String accountId, String username,
                                String ipAddress, String method, String endpoint, String queryText,
                                String action, String resourceType, String resourceId, int statusCode,
                                boolean success, int durationMs, String userAgent) {
        try {
            mapper.insertOperation(cut(traceId, 64), blankToNull(organizationId),
                    blankToNull(accountId), cut(defaultText(username, "anonymous"), 100),
                    cut(ipAddress, 80), cut(method, 12), cut(endpoint, 500),
                    cut(queryText, 1000), cut(action, 120), cut(resourceType, 80),
                    cut(resourceId, 80), statusCode, success, Math.max(0, durationMs),
                    cut(userAgent, 500));
        } catch (RuntimeException failure) {
            log.warn("Operation log write failed: {}", failure.getMessage());
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordError(String traceId, String organizationId, String accountId, String username,
                            String ipAddress, String method, String endpoint, int statusCode,
                            String severity, String errorCode, String userMessage,
                            String technicalMessage, Throwable exception) {
        try {
            mapper.insertError(cut(traceId, 64), blankToNull(organizationId), blankToNull(accountId),
                    cut(defaultText(username, "anonymous"), 100), cut(ipAddress, 80), cut(method, 12),
                    cut(endpoint, 500), statusCode, cut(severity, 12), cut(errorCode, 80),
                    cut(userMessage, 1000), cut(technicalMessage, 4000),
                    cut(exception == null ? null : exception.getClass().getName(), 300),
                    cut(stackTrace(exception), 16000));
        } catch (RuntimeException failure) {
            log.warn("Error log write failed: {}", failure.getMessage());
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordLogin(String traceId, String organizationId, String accountId, String username,
                            String ipAddress, String userAgent, boolean success, String failureReason) {
        try {
            mapper.insertLogin(cut(traceId, 64), blankToNull(organizationId), blankToNull(accountId),
                    cut(defaultText(username, "unknown"), 100), cut(ipAddress, 80),
                    cut(userAgent, 500), success, cut(failureReason, 300));
        } catch (RuntimeException failure) {
            log.warn("Login log write failed: {}", failure.getMessage());
        }
    }

    public Map<String, Object> overview(String organizationId, int requestedDays,
                                        String rawQuery, int requestedLimit) {
        int days = Math.max(1, Math.min(requestedDays, 90));
        int limit = Math.max(10, Math.min(requestedLimit, 200));
        String query = rawQuery == null ? "" : rawQuery.strip();
        if (query.length() > 100) query = query.substring(0, 100);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("generated_at", Instant.now().toString());
        result.put("window_days", days);
        result.put("query", query);
        result.put("summary", mapper.summary(organizationId, days));
        result.put("operations", mapper.operations(organizationId, days, query, limit));
        result.put("errors", mapper.errors(organizationId, days, query, limit));
        result.put("logins", mapper.logins(organizationId, days, query, limit));
        result.put("audits", mapper.audits(organizationId, query, Math.min(limit, 100)));
        result.put("behavior", mapper.behaviorEvents(organizationId, days, Math.min(limit, 100)));
        result.put("interests", mapper.interests(organizationId, 40));
        return result;
    }

    private String stackTrace(Throwable exception) {
        if (exception == null) return null;
        StringWriter value = new StringWriter();
        exception.printStackTrace(new PrintWriter(value));
        return value.toString();
    }

    private String cut(String value, int max) {
        if (value == null || value.isBlank()) return value;
        return value.length() <= max ? value : value.substring(0, max);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private String defaultText(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
