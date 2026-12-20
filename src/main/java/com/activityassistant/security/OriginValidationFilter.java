// 检查带会话且含 Origin 的写请求来源。

package com.activityassistant.security;

import com.activityassistant.config.AppProperties;
import com.activityassistant.service.AuthService;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

@Component
public class OriginValidationFilter extends OncePerRequestFilter {
    // 限定需要检查的写操作。读请求和写请求分开判断。
    private static final Set<String> MUTATING = Set.of("POST", "PUT", "PATCH", "DELETE");
    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    // 用配置中的公开站点地址核对来源，拒绝时通过同一 JSON 编码器写出错误。
    public OriginValidationFilter(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    // 这个过滤器补充 Cookie 来源检查。身份是否有效仍由会话过滤器判断。
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // 这里只检查是否携带会话 Cookie，不提前解析 JWT。
        boolean hasSession = request.getCookies() != null && Arrays.stream(request.getCookies())
                .anyMatch(cookie -> AuthService.SESSION_COOKIE.equals(cookie.getName()));
        String origin = request.getHeader("Origin");
        // 仅在写请求同时携带 Cookie 与 Origin 时检查来源。拒绝后结束过滤链，不进入业务方法。
        if (MUTATING.contains(request.getMethod()) && hasSession && origin != null && !allowed(origin)) {
            response.setStatus(403);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            objectMapper.writeValue(response.getWriter(), Map.of("detail", "请求来源不受信任"));
            return;
        }
        // 没触发来源拒绝条件时继续交给后续身份与路由检查。
        chain.doFilter(request, response);
    }

    // 去掉地址末尾的斜杠后比较配置的站点来源，同时兼容本地开发端口。
    private boolean allowed(String origin) {
        String value = origin.replaceAll("/$", "");
        return value.equals(properties.publicBaseUrl().replaceAll("/$", ""))
                || value.matches("https?://(127\\.0\\.0\\.1|localhost)(:\\d+)?");
    }
}
