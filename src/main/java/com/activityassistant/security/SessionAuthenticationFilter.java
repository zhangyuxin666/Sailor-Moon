// 从 Cookie 查会话、建立 Spring Security 身份并限制未改初始密码账号。

package com.activityassistant.security;

import com.activityassistant.service.AuthService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
//登录认证过滤器
@Component
public class SessionAuthenticationFilter extends OncePerRequestFilter {
    // 强制改密期间的只读例外。用户需要能加载页面、静态资源和登录状态，才能完成改密。
    private static final Set<String> PUBLIC_READ_PATHS = Set.of(
            "/", "/login", "/portal", "/agent", "/assignments", "/members", "/settings", "/activity", "/analytics", "/privacy",
            "/activity-tasks", "/my-notifications", "/favorites", "/my-files", "/discover", "/my-tasks",
            "/auth/status", "/auth/login-methods", "/auth/wechat/callback", "/health", "/health/ready", "/cluster/node", "/actuator/health",
            "/actuator/health/liveness", "/actuator/health/readiness");
    // 写请求使用单独的白名单，不能因为某路径允许 GET 就同时允许 POST。
    private static final Set<String> AUTH_POST_PATHS = Set.of(
            "/auth/login", "/auth/bootstrap", "/auth/change-password", "/auth/logout",
            "/auth/phone/code", "/auth/phone/login", "/auth/email/code", "/auth/email/login", "/auth/wechat/start",
            "/auth/password-reset/phone/code", "/auth/password-reset/email/code", "/auth/password-reset");

    private final AuthService authService;

    // 将令牌验证和数据库会话核对交给 AuthService，过滤器只负责处理 HTTP 请求和安全上下文。
    public SessionAuthenticationFilter(AuthService authService) {
        this.authService = authService;
    }

    // 每个请求进入业务控制器前执行。即使前端隐藏了按钮，直接发出的 HTTP 请求也会经过这里。
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 从所有 Cookie 中按名称找出 activity_session。浏览器第一次访问时可能完全没有 Cookie。
        String token = request.getCookies() == null ? null : Arrays.stream(request.getCookies())
                .filter(cookie -> AuthService.SESSION_COOKIE.equals(cookie.getName()))
                .map(Cookie::getValue).findFirst().orElse(null);
        // 先验 JWT，再查未撤销的会话和账号状态。验证失败就保持匿名，后续路由规则决定是否拒绝访问。
        AccountPrincipal account = authService.findByRawToken(token).orElse(null);
        if (account != null) {
            // ROLE_ 前缀供 hasRole 匹配基础身份。班委的附加权限由 WorkspaceAccess 按目标组织另查。
            List<SimpleGrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_" + account.role().toUpperCase()));
            // 把账号主体放到当前请求的安全上下文，控制器的 @AuthenticationPrincipal 从这里获取 actor。
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(account, token, authorities));
            // 被重置密码的账号必须先改密。错误码让前端引导去设置页，return 阻止业务继续执行。
            if (account.forcePasswordChange() > 0 && !allowedBeforePasswordChange(request)) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType("application/json");
                response.setCharacterEncoding("UTF-8");
                response.getWriter().write("{\"detail\":\"请先修改初始密码或重置后的密码\",\"code\":\"password_change_required\"}");
                return;
            }
        }
        // 继续后续安全检查和控制器调用。这里放行到下一环节不代表已获得业务权限。
        chain.doFilter(request, response);
    }

    // 强制改密的路径检查按应用内路径执行，兼容部署在非根路径的 Tomcat。
    private boolean allowedBeforePasswordChange(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        // 先校验上下文边界，再截去上下文前缀，避免把相似前缀误判成当前应用。
        if (!contextPath.isEmpty()) {
            if (!path.equals(contextPath) && !path.startsWith(contextPath + "/")) return false;
            path = path.substring(contextPath.length());
        }
        if (path.isEmpty()) path = "/";
        // 只接受规范路径。遇到编码分隔符、矩阵参数、重复斜杠或父目录标记时拒绝走白名单。
        if (path.contains("%") || path.contains(";") || path.contains("\\") || path.contains("//") || path.contains("..")) return false;
        String method = request.getMethod();
        // 只读页面允许精确路径、静态资源和规定格式的动态 ID。
        if ("GET".equals(method) || "HEAD".equals(method)) {
            return PUBLIC_READ_PATHS.contains(path)
                    || path.startsWith("/assets/") || path.startsWith("/static/")
                    || path.matches("/favicon\\.[A-Za-z0-9]+")
                    || path.matches("/activity/[A-Za-z0-9_-]+")
                    || path.matches("/forms/[A-Za-z0-9_-]+")
                    || path.matches("/public/forms/[A-Za-z0-9_-]+");
        }
        // POST 除认证操作外，还保留公开报名和指定的内部事件入口，各自的业务校验仍然执行。
        if ("POST".equals(method)) {
            return AUTH_POST_PATHS.contains(path)
                    || path.matches("/forms/[A-Za-z0-9_-]+/registrations");
        }
        // 未明确放行的方法或路径在强制改密阶段一律拦截。
        return false;
    }
}
