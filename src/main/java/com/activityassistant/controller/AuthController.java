/**
 * 【项目源码注解】
 *
 * 代码层：HTTP 接口层
 * 主要职责：接收浏览器请求、校验输入、调用业务服务并组织 HTTP 响应。
 * 本文件重点：AuthController
 * 阅读提示：业务规则通常不在这里，应继续查看 service。
 */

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
    // 依赖注入：认证业务、账号管理、运行参数和 JSON 序列化工具都由 Spring 提供。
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

    // 登录状态：前端用它判断系统是否初始化、当前是否已经登录以及登录账号信息。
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

    // 首次启动：创建第一个管理者、组织和管理者密码，成功后直接建立登录会话。
    @PostMapping("/auth/bootstrap")
    ResponseEntity<Map<String, Object>> bootstrap(@Valid @RequestBody ApiModels.BootstrapRequest body) {
        AuthService.LoginResult result = auth.bootstrap(body);
        return withCookie(result);
    }

    // 用户名密码登录：请求体由 @RequestBody 转换，AuthService 负责检查账号和密码。
    @PostMapping("/auth/login")
    ResponseEntity<Map<String, Object>> login(@Valid @RequestBody ApiModels.LoginRequest body,
                                               HttpServletRequest request) {
        return withCookie(auth.login(body, request.getRemoteAddr(), request.getHeader("User-Agent")));
    }

    // 普通账号注册：创建账号后同样写入登录 Cookie，并按账号真实角色进入系统。
    @PostMapping("/auth/register")
    ResponseEntity<Map<String, Object>> register(@Valid @RequestBody ApiModels.RegisterRequest body) {
        return withCookie(auth.register(body));
    }

    // 退出登录：删除数据库中的当前会话，并让浏览器中的 Cookie 立即过期。
    @PostMapping("/auth/logout")
    ResponseEntity<Map<String, String>> logout(HttpServletRequest request) {
        auth.logout(rawToken(request));
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, expiredCookie().toString()).body(Map.of("status", "ok"));
    }

    // 修改密码：必须验证旧密码；修改成功后要求所有设备重新登录。
    @PostMapping("/auth/change-password")
    ResponseEntity<Map<String, Object>> changePassword(Authentication authentication,
                                                        @Valid @RequestBody ApiModels.PasswordChangeRequest body) {
        auth.changePassword(required(authentication), body.currentPassword(), body.newPassword());
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, expiredCookie().toString())
                .body(Map.of("status", "ok", "reauthenticate", true));
    }

    // 管理者重置指定账号的密码；具体组织权限由 AccountAdministrationService 检查。
    @PostMapping("/accounts/{accountId}/reset-password")
    Map<String, Object> resetPassword(Authentication authentication, @PathVariable String accountId,
                                      @Valid @RequestBody ApiModels.PasswordResetRequest body) {
        return accounts.resetPassword(required(authentication), accountId, body.newPassword());
    }

    // 隐私协议：只有明确勾选同意后才记录账号同意时间和请求来源。
    @PostMapping("/privacy/consent")
    Map<String, String> privacy(Authentication authentication, HttpServletRequest request,
                                @RequestBody ApiModels.PrivacyConsentRequest body) {
        if (!body.accept()) throw ApiException.badRequest("必须同意隐私政策后才能继续使用");
        return accounts.acceptPrivacy(required(authentication), request.getRemoteAddr());
    }

    // 账号审计：返回登录、改密等敏感操作记录，仅授权账号可以查看。
    @GetMapping("/audit-logs")
    Map<String, Object> auditLogs(Authentication authentication,
                                  @RequestParam(defaultValue = "100") int limit) {
        return accounts.auditLogs(required(authentication), limit);
    }

    // 个人数据导出：把当前账号相关数据作为 JSON 附件下载。
    @GetMapping("/account/export")
    ResponseEntity<byte[]> export(Authentication authentication) throws JsonProcessingException {
        Map<String, Object> payload = accounts.export(required(authentication));
        byte[] data = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(payload).getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"my-data.json\"").body(data);
    }

    // 删除账号：服务层检查当前账号是否有资格删除，并清理相关会话。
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
