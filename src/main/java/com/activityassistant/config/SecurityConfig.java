// 配置 Spring Security 路由准入、认证失败响应、安全头和过滤器。

package com.activityassistant.config;

import com.activityassistant.security.OriginValidationFilter;
import com.activityassistant.security.RequestLogFilter;
import com.activityassistant.security.SessionAuthenticationFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

import java.util.Map;

@Configuration
// 启用方法级安全检查，使 WorkspaceService 上的 @PreAuthorize 能在业务方法执行前生效。
@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
public class SecurityConfig {
    // 禁用 Servlet 容器对请求日志过滤器的自动注册，下面在安全链中指定它的位置，避免重复记录。
    @Bean
    FilterRegistrationBean<RequestLogFilter> requestLogFilterRegistration(RequestLogFilter filter) {
        FilterRegistrationBean<RequestLogFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    // 组装过滤器链。先为 URL 设置基本访问条件，组织与按钮权限由服务层继续校验。
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            SessionAuthenticationFilter sessionFilter,
                                            OriginValidationFilter originFilter,
                                            RequestLogFilter requestLogFilter,
                                            ObjectMapper objectMapper) throws Exception {
        http
                // 关闭框架默认的 CSRF 令牌校验。当前项目依赖 SameSite Cookie 和 OriginValidationFilter 的来源检查。
                .csrf(csrf -> csrf.disable())
                // STATELESS 表示 Spring Security 不使用 HttpSession 保存身份。每次请求仍会核对项目自己的会话表。
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 路由按声明顺序匹配。先放行登录入口，再限制仅允许参与者执行的操作。
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/auth/login-methods", "/auth/wechat/callback").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/phone/code", "/auth/phone/login",
                                "/auth/email/code", "/auth/email/login", "/auth/wechat/start",
                                "/auth/password-reset/phone/code", "/auth/password-reset/email/code",
                                "/auth/password-reset").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/search", "/api/search/suggest", "/api/search/health").permitAll()
                        .requestMatchers("/activities/*/reactions", "/activities/*/reactions/*", "/me/favorites")
                        .hasRole("PARTICIPANT")
                        .requestMatchers("/discovery/activities", "/discovery/activities/**").hasRole("PARTICIPANT")
                        // 浏览器刷新工作台时需要先拿到网页外壳。开放 /workspace 页面不会放行 /auth/workspace 数据接口。
                        .requestMatchers("/", "/login", "/portal", "/agent", "/assignments", "/members",
                                "/activity-tasks", "/my-notifications", "/favorites", "/my-files", "/discover", "/my-tasks",
                                "/workspace", "/settings", "/chat", "/knowledge", "/search", "/logs", "/participation", "/templates", "/analytics",
                                "/activity", "/activity/**", "/privacy", "/static/**", "/assets/**", "/favicon.*",
                                "/health", "/health/ready", "/cluster/node", "/actuator/health/**", "/auth/status",
                                "/auth/bootstrap", "/auth/login", "/auth/register", "/public/forms/**", "/forms/**",
                                "/forms/*/registrations").permitAll()
                        // 没有匹配到前面规则的接口要求当前请求已有认证身份。
                        .anyRequest().authenticated())
                // 本项目未登录时也返回 403。前端通过 authentication_required 区分会话失效和普通权限不足。
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, exception) -> {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    objectMapper.writeValue(response.getWriter(), Map.of("detail", "登录会话已失效，请重新登录", "code", "authentication_required"));
                }))
                // 设置响应安全头，限制内容嗅探、页面嵌入、来源信息和可加载资源。
                .headers(headers -> headers
                        .contentTypeOptions(options -> {})
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(policy -> policy.policy(org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'"))
                        .addHeaderWriter(new StaticHeadersWriter("Permissions-Policy",
                                "camera=(), microphone=(), geolocation=(), payment=(), usb=()"))
                        .addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Opener-Policy", "same-origin")))
                // 来源与身份检查都在匿名认证前执行。日志过滤器放在身份过滤器之后，便于记录当前操作者。
                .addFilterBefore(originFilter, AnonymousAuthenticationFilter.class)
                .addFilterBefore(sessionFilter, AnonymousAuthenticationFilter.class)
                .addFilterAfter(requestLogFilter, SessionAuthenticationFilter.class);
        return http.build();
    }
}
