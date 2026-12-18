package com.activityassistant.security;

import com.activityassistant.service.AuthService;
import com.activityassistant.service.LogService;
import com.activityassistant.support.TraceContext;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Generates a trace ID and records every business/API request after it completes. */
@Component
//	为请求生成 trace ID，记录接口操作
public class RequestLogFilter extends OncePerRequestFilter {
    private static final Set<String> PAGE_PATHS = Set.of(
            "/", "/login", "/privacy", "/portal", "/agent", "/assignments", "/members",
            "/activity-tasks", "/my-notifications", "/favorites", "/settings", "/chat", "/knowledge",
            "/search", "/logs", "/participation", "/templates", "/analytics");

    private final LogService logs;
    private final AuthService auth;

    public RequestLogFilter(LogService logs, AuthService auth) {
        this.logs = logs;
        this.auth = auth;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String traceId = traceId(request);
        request.setAttribute(TraceContext.REQUEST_ATTRIBUTE, traceId);
        response.setHeader("X-Trace-Id", traceId);
        TraceContext.begin(traceId);
        long started = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            int duration = (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000L);
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            AccountPrincipal account = authentication != null
                    && authentication.getPrincipal() instanceof AccountPrincipal principal ? principal : null;
            String organizationId = "";
            if (account != null) {
                try {
                    organizationId = auth.organizationOf(account.id());
                } catch (RuntimeException ignored) {
                    // Observability must never alter the business request result.
                }
            }
            Resource resource = resource(path(request));
            int status = response.getStatus();
            logs.recordOperation(traceId, organizationId, account == null ? null : account.id(),
                    account == null ? "anonymous" : account.username(), clientIp(request),
                    request.getMethod(), path(request), sanitizedQuery(request.getQueryString()),
                    action(request.getMethod(), path(request), resource.type()), resource.type(),
                    resource.id(), status, status < 400, duration,
                    request.getHeader("User-Agent"));
            TraceContext.end();
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = path(request);
        String method = request.getMethod();
        if (path.startsWith("/assets/") || path.startsWith("/static/")
                || path.startsWith("/favicon") || path.startsWith("/actuator/")
                || path.equals("/health") || path.equals("/health/ready")
                || path.startsWith("/cluster/") || path.equals("/api/logs/overview")) {
            return true;
        }
        if (("GET".equals(method) || "HEAD".equals(method)) && PAGE_PATHS.contains(path)) {
            return true;
        }
        return "GET".equals(method) && (
                path.matches("/activity/[^/]+")
                        || path.matches("/forms/[^/]+")
                        || path.matches("/public/forms/[^/]+"));
    }

    private String traceId(HttpServletRequest request) {
        String supplied = request.getHeader("X-Trace-Id");
        if (supplied != null && supplied.matches("[A-Za-z0-9_-]{12,64}")) return supplied;
        return UUID.randomUUID().toString().replace("-", "");
    }

    private String path(HttpServletRequest request) {
        String path = request.getRequestURI();
        String context = request.getContextPath();
        if (!context.isEmpty() && path.startsWith(context)) path = path.substring(context.length());
        return path.isBlank() ? "/" : path;
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",", 2)[0].trim();
        String realIp = request.getHeader("X-Real-IP");
        return realIp == null || realIp.isBlank() ? request.getRemoteAddr() : realIp;
    }

    private String sanitizedQuery(String raw) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder result = new StringBuilder();
        for (String part : raw.split("&")) {
            if (!result.isEmpty()) result.append('&');
            int separator = part.indexOf('=');
            String key = separator < 0 ? part : part.substring(0, separator);
            String lower = key.toLowerCase(Locale.ROOT);
            boolean sensitive = lower.contains("password") || lower.contains("token")
                    || lower.contains("secret") || lower.contains("code");
            result.append(key).append(separator < 0 ? "" : "=" + (sensitive ? "***" : part.substring(separator + 1)));
            if (result.length() >= 1000) return result.substring(0, 1000);
        }
        return result.toString();
    }

    private String action(String method, String path, String resourceType) {
        if ("/auth/login".equals(path)) return "auth.login";
        if ("/auth/logout".equals(path)) return "auth.logout";
        if ("/auth/register".equals(path)) return "auth.register";
        if ("/api/search/suggest".equals(path)) return "search.suggest";
        if ("/api/search".equals(path)) return "search.query";
        if ("/api/search/reindex".equals(path)) return "search.reindex";
        if ("/behavior/events".equals(path)) return "behavior.record";
        return resourceType + "." + method.toLowerCase(Locale.ROOT);
    }

    private Resource resource(String path) {
        String[] parts = path.split("/");
        String first = parts.length > 1 ? parts[1] : "";
        String type = switch (first) {
            case "activities" -> "activity";
            case "classes" -> "class";
            case "knowledge" -> "knowledge";
            case "todos" -> "todo";
            case "tasks" -> "task";
            case "forms" -> "form";
            case "runs" -> "run";
            case "analytics" -> "analytics";
            case "audit-logs" -> "audit";
            case "api" -> parts.length > 2 ? parts[2] : "api";
            default -> first.isBlank() ? "system" : first;
        };
        String id = null;
        if ("knowledge".equals(first) && parts.length > 3 && "documents".equals(parts[2])) {
            id = parts[3];
        } else if (parts.length > 2 && !Set.of("search", "overview", "documents", "status", "events")
                .contains(parts[2])) {
            id = parts[2];
        }
        return new Resource(type, id);
    }

    private record Resource(String type, String id) {}
}
