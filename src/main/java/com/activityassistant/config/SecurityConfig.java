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

import java.util.Map;

@Configuration
@org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity
public class SecurityConfig {
    @Bean
    FilterRegistrationBean<RequestLogFilter> requestLogFilterRegistration(RequestLogFilter filter) {
        FilterRegistrationBean<RequestLogFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setEnabled(false);
        return registration;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http,
                                            SessionAuthenticationFilter sessionFilter,
                                            OriginValidationFilter originFilter,
                                            RequestLogFilter requestLogFilter,
                                            ObjectMapper objectMapper) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/auth/login-methods", "/auth/wechat/callback").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/phone/code", "/auth/phone/login", "/auth/wechat/start").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/search", "/api/search/suggest", "/api/search/health").permitAll()
                        .requestMatchers("/activities/*/reactions", "/activities/*/reactions/*", "/me/favorites")
                        .hasRole("PARTICIPANT")
                        .requestMatchers("/discovery/activities", "/discovery/activities/**").hasRole("PARTICIPANT")
                        .requestMatchers("/", "/login", "/portal", "/agent", "/assignments", "/members",
                                "/activity-tasks", "/my-notifications", "/favorites", "/my-files", "/discover", "/my-tasks",
                                "/workspace", "/settings", "/chat", "/knowledge", "/search", "/logs", "/participation", "/templates", "/analytics",
                                "/activity", "/activity/**", "/privacy", "/static/**", "/assets/**", "/favicon.*",
                                "/health", "/health/ready", "/cluster/node", "/actuator/health/**", "/auth/status",
                                "/auth/bootstrap", "/auth/login", "/auth/register", "/public/forms/**", "/forms/**",
                                "/forms/*/registrations", "/internal/qq/**").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, exception) -> {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.setCharacterEncoding("UTF-8");
                    objectMapper.writeValue(response.getWriter(), Map.of("detail", "登录会话已失效，请重新登录", "code", "authentication_required"));
                }))
                .headers(headers -> headers
                        .contentTypeOptions(options -> {})
                        .frameOptions(frame -> frame.deny())
                        .referrerPolicy(policy -> policy.policy(org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN))
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; connect-src 'self'")))
                .addFilterBefore(originFilter, AnonymousAuthenticationFilter.class)
                .addFilterBefore(sessionFilter, AnonymousAuthenticationFilter.class)
                .addFilterAfter(requestLogFilter, SessionAuthenticationFilter.class);
        return http.build();
    }
}
