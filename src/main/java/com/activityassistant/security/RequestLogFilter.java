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

// 生成请求追踪号，记录业务接口的耗时和响应状态。工作台审计另外记录具体业务动作及结果。
@Component
public class RequestLogFilter extends OncePerRequestFilter {
    // 这些路径用于排除普通页面加载，减少访问一次工作台就产生多条无关记录的情况。
    private static final Set<String> PAGE_PATHS = Set.of(
            "/", "/login", "/privacy", "/portal", "/agent", "/assignments", "/members",
            "/activity-tasks", "/my-notifications", "/favorites", "/settings", "/chat", "/knowledge",
            "/search", "/logs", "/participation", "/templates", "/analytics");

    private final LogService logs;
    private final AuthService auth;

    // 依赖日志服务写入操作记录，身份服务补充组织信息。
    public RequestLogFilter(LogService logs, AuthService auth) {
        this.logs = logs;
        this.auth = auth;
    }

    // 请求进入和返回时各处理一次，使用同一追踪号关联操作日志、异常日志和业务审计。
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 请求属性供异常处理器读取，响应头供浏览器排查问题，TraceContext 供当前线程上的业务代码使用。
        String traceId = traceId(request);
        request.setAttribute(TraceContext.REQUEST_ATTRIBUTE, traceId);
        response.setHeader("X-Trace-Id", traceId);
        TraceContext.begin(traceId);
        // 单调时钟适合计算耗时。finally 确保下游抛出异常时也会尝试采集请求信息。
        long started = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            // 纳秒差值换算成毫秒，限制到数据库整数字段可以表示的范围。
            int duration = (int) Math.min(Integer.MAX_VALUE, (System.nanoTime() - started) / 1_000_000L);
            // 从安全上下文提取账号，未登录或匿名主体走匿名记录分支。
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            AccountPrincipal account = authentication != null
                    && authentication.getPrincipal() instanceof AccountPrincipal principal ? principal : null;
            String organizationId = "";
            if (account != null) {
                try {
                    organizationId = auth.organizationOf(account.id());
                } catch (RuntimeException ignored) {
                    // 组织查询失败时保留已得到的请求信息，不让辅助查询改变业务结果。
                }
            }
            Resource resource = resource(path(request));
            int status = response.getStatus();
            // 将路径归类为资源和动作。只对查询字符串做指定字段遮盖，不能把敏感参数随意放入 URL。
            logs.recordOperation(traceId, organizationId, account == null ? null : account.id(),
                    account == null ? "anonymous" : account.username(), clientIp(request),
                    request.getMethod(), path(request), sanitizedQuery(request.getQueryString()),
                    action(request.getMethod(), path(request), resource.type()), resource.type(),
                    resource.id(), status, status < 400, duration,
                    request.getHeader("User-Agent"));
            // 清除本次请求的追踪上下文，避免线程复用时把两个请求关联到同一编号。
            TraceContext.end();
        }
    }

    // 返回 true 表示跳过请求日志，这个判断不会授予接口访问权限。
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = path(request);
        String method = request.getMethod();
        // 静态资源、探活和部分日志查询不记录，减少高频噪声及日志自我统计。
        if (path.startsWith("/assets/") || path.startsWith("/static/")
                || path.startsWith("/favicon") || path.startsWith("/actuator/")
                || path.equals("/health") || path.equals("/health/ready")
                || path.startsWith("/cluster/") || path.equals("/api/logs/overview")) {
            return true;
        }
        // 只跳过读页面的请求。相同路径的写操作仍需进入业务日志。
        if (("GET".equals(method) || "HEAD".equals(method)) && PAGE_PATHS.contains(path)) {
            return true;
        }
        return "GET".equals(method) && (
                path.matches("/activity/[^/]+")
                        || path.matches("/forms/[^/]+")
                        || path.matches("/public/forms/[^/]+"));
    }

    // 只复用满足长度和字符集要求的外部追踪号，格式不符时自行生成。
    private String traceId(HttpServletRequest request) {
        String supplied = request.getHeader("X-Trace-Id");
        if (supplied != null && supplied.matches("[A-Za-z0-9_-]{12,64}")) return supplied;
        return UUID.randomUUID().toString().replace("-", "");
    }

    // 去掉应用部署前缀，让不同 Tomcat 上下文中的同一业务路由有相同统计口径。
    private String path(HttpServletRequest request) {
        String path = request.getRequestURI();
        String context = request.getContextPath();
        if (!context.isEmpty() && path.startsWith(context)) path = path.substring(context.length());
        return path.isBlank() ? "/" : path;
    }

    // 优先读取代理提供的来源地址，缺少转发头时回退到服务器看到的连接地址。
    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",", 2)[0].trim();
        String realIp = request.getHeader("X-Real-IP");
        return realIp == null || realIp.isBlank() ? request.getRemoteAddr() : realIp;
    }

    // 遍历查询参数，保留名称，对指定敏感键遮盖值，并对结果长度设上限。
    private String sanitizedQuery(String raw) {
        if (raw == null || raw.isBlank()) return "";
        StringBuilder result = new StringBuilder();
        for (String part : raw.split("&")) {
            if (!result.isEmpty()) result.append('&');
            int separator = part.indexOf('=');
            String key = separator < 0 ? part : part.substring(0, separator);
            String lower = key.toLowerCase(Locale.ROOT);
            // 按参数名的小写形式识别密码、令牌、密钥和验证码。这里不检查请求体。
            boolean sensitive = lower.contains("password") || lower.contains("token")
                    || lower.contains("secret") || lower.contains("code");
            result.append(key).append(separator < 0 ? "" : "=" + (sensitive ? "***" : part.substring(separator + 1)));
            if (result.length() >= 1000) return result.substring(0, 1000);
        }
        return result.toString();
    }

    // 常用接口使用明确的动作名，未单列的路由回退到通用资源与方法组合。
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

    // 从路径片段推断业务资源，用于日志过滤。真正的资源归属检查在对应服务层。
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
        // 知识文档的 ID 位于更深的路径层级，通用路径还要排除 overview 等功能名称。
        if ("knowledge".equals(first) && parts.length > 3 && "documents".equals(parts[2])) {
            id = parts[3];
        } else if (parts.length > 2 && !Set.of("search", "overview", "documents", "status", "events")
                .contains(parts[2])) {
            id = parts[2];
        }
        return new Resource(type, id);
    }

    // 将资源类别和编号一起传给日志记录方法，避免两个字段在不同步骤被混用。
    private record Resource(String type, String id) {}
}