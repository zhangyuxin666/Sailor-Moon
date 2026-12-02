// 处理密码登录、注册、初始化、改密、退出及账号相关 HTTP 接口。

package com.activityassistant.controller;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.config.AppProperties;
import com.activityassistant.service.AccountAdministrationService;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.AuthService;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class AuthController {
    private final AuthService auth;
    private final AccountAdministrationService accounts;
    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    public AuthController(AuthService auth, AccountAdministrationService accounts, AppProperties properties,
                          ObjectMapper objectMapper) {
        this.auth = auth;
        this.accounts = accounts;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/auth/status")
    Map<String, Object> status(Authentication authentication) {
        AccountPrincipal account = optional(authentication);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("initialized", auth.initialized());
        if (account == null) {
            result.put("account", null);
        } else {
            Map<String, Object> publicAccount = account.toPublicMap();
            publicAccount.put("privacy_accepted", accounts.hasAcceptedPrivacy(account.id()));
            result.put("account", publicAccount);
        }
        return result;
    }

    @PostMapping("/auth/bootstrap")
    ResponseEntity<Map<String, Object>> bootstrap(@Valid @RequestBody ApiModels.BootstrapRequest body) {
        AuthService.LoginResult result = auth.bootstrap(body);
        return withCookie(result);
    }

    @PostMapping("/auth/login")
    ResponseEntity<Map<String, Object>> login(@Valid @RequestBody ApiModels.LoginRequest body,
                                               HttpServletRequest request) {
        return withCookie(auth.login(body, request.getRemoteAddr()));
    }

    @PostMapping("/auth/register")
    ResponseEntity<Map<String, Object>> register(@Valid @RequestBody ApiModels.RegisterRequest body) {
        return withCookie(auth.register(body));
    }

    @PostMapping("/auth/logout")
    ResponseEntity<Map<String, String>> logout(HttpServletRequest request) {
        auth.logout(rawToken(request));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, expiredCookie().toString()).body(Map.of("status", "ok"));
    }

    @PostMapping("/auth/change-password")
    ResponseEntity<Map<String, Object>> changePassword(Authentication authentication,
                                                        @Valid @RequestBody ApiModels.PasswordChangeRequest body) {
        auth.changePassword(required(authentication), body.currentPassword(), body.newPassword());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, expiredCookie().toString())
                .body(Map.of("status", "ok", "reauthenticate", true));
    }

    @PostMapping("/accounts/{accountId}/reset-password")
    Map<String, Object> resetPassword(Authentication authentication, @PathVariable String accountId,
                                      @Valid @RequestBody ApiModels.PasswordResetRequest body) {
        return accounts.resetPassword(required(authentication), accountId, body.newPassword());
    }

    @PostMapping("/privacy/consent")
    Map<String, String> privacy(Authentication authentication, HttpServletRequest request,
                                @RequestBody ApiModels.PrivacyConsentRequest body) {
        if (!body.accept()) throw ApiException.badRequest("必须同意隐私政策后才能继续使用");
        return accounts.acceptPrivacy(required(authentication), request.getRemoteAddr());
    }

    @GetMapping("/audit-logs")
    Map<String, Object> auditLogs(Authentication authentication,
                                  @RequestParam(defaultValue = "100") int limit) {
        return accounts.auditLogs(required(authentication), limit);
    }

    @GetMapping("/account/export")
    ResponseEntity<byte[]> export(Authentication authentication) throws JsonProcessingException {
        Map<String, Object> payload = accounts.export(required(authentication));
        byte[] data = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"my-data.json\"").body(data);
    }

    @DeleteMapping("/account")
    ResponseEntity<Map<String, String>> deleteAccount(Authentication authentication) {
        Map<String, String> result = accounts.deleteAccount(required(authentication));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, expiredCookie().toString()).body(result);
    }

    static AccountPrincipal required(Authentication authentication) {
        AccountPrincipal account = optional(authentication);
        if (account == null) throw ApiException.forbidden("请先登录");
        return account;
    }

    static AccountPrincipal optional(Authentication authentication) {
        return authentication != null && authentication.getPrincipal() instanceof AccountPrincipal account ? account : null;
    }

    private ResponseEntity<Map<String, Object>> withCookie(AuthService.LoginResult result) {
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, sessionCookie(properties, result.token()).toString())
                .body(result.account().toPublicMap());
    }

    static ResponseCookie sessionCookie(AppProperties properties, String token) {
        return ResponseCookie.from(AuthService.SESSION_COOKIE, token).httpOnly(true).secure(properties.cookieSecure())
                .sameSite("Strict").path("/").maxAge(Duration.ofDays(properties.sessionDays())).build();
    }

    private ResponseCookie expiredCookie() {
        return ResponseCookie.from(AuthService.SESSION_COOKIE, "").httpOnly(true).secure(properties.cookieSecure())
                .sameSite("Strict").path("/").maxAge(Duration.ZERO).build();
    }

    static String rawToken(HttpServletRequest request) {
        if (request.getCookies() == null) return null;
        return Arrays.stream(request.getCookies()).filter(cookie -> AuthService.SESSION_COOKIE.equals(cookie.getName()))
                .map(Cookie::getValue).findFirst().orElse(null);
    }
}
