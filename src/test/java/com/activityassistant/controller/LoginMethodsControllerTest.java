// 验证短信和邮箱登录会话、微信扫码浏览器流程。

package com.activityassistant.controller;

import com.activityassistant.config.AppProperties;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.AuthService;
import com.activityassistant.service.LoginMethods;
import com.activityassistant.service.LogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class LoginMethodsControllerTest {
    private final LoginMethods methods = mock(LoginMethods.class);
    private final LogService logs = mock(LogService.class);
    private final AppProperties properties = mock(AppProperties.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new LoginMethodsController(methods, properties))
            .setControllerAdvice(new ApiExceptionHandler(logs, mock(AuthService.class)))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(
                    new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)))
            .build();

    @ParameterizedTest
    @ValueSource(strings = {"phone", "email"})
    void codeLoginConsumesSnakeCaseChallengeAndUsesExistingSessionCookie(String provider) throws Exception {
        String challenge = "a".repeat(32);
        when(properties.cookieSecure()).thenReturn(true);
        when(properties.sessionDays()).thenReturn(7);
        if ("phone".equals(provider)) when(methods.loginByPhone(challenge, "123456")).thenReturn(login());
        else when(methods.loginByEmail(challenge, "123456")).thenReturn(login());

        mvc.perform(post("/auth/{provider}/login", provider).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"challenge_id\":\"" + challenge + "\",\"code\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(cookie().httpOnly(AuthService.SESSION_COOKIE, true))
                .andExpect(cookie().secure(AuthService.SESSION_COOKIE, true))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Strict")))
                .andExpect(jsonPath("$.force_password_change").value(1))
                .andExpect(content().string(not(containsString("session-token"))));
    }

    @ParameterizedTest
    @CsvSource({"phone,13800138000", "email,member@example.test"})
    void passwordResetUsesSeparateChallengeAndDoesNotSignIn(String provider, String subject) throws Exception {
        String challenge = "b".repeat(32);
        when(methods.sendPasswordResetCode(provider, subject, "127.0.0.1")).thenReturn(challenge);
        mvc.perform(post("/auth/password-reset/{provider}/code", provider).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"%s\":\"%s\"}".formatted(provider, subject)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challenge_id").value(challenge))
                .andExpect(jsonPath("$.code").doesNotExist());

        mvc.perform(post("/auth/password-reset").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"provider":"%s","challenge_id":"%s","code":"012345","new_password":"New-password-123"}
                                """.formatted(provider, challenge)))
                .andExpect(status().isNoContent())
                .andExpect(header().doesNotExist(HttpHeaders.SET_COOKIE))
                .andExpect(content().string(""));
        verify(methods).resetPassword(provider, challenge, "012345", "New-password-123");
    }

    @Test
    void invalidResetPasswordDoesNotReachServiceOrExposeRejectedValuesInLogs() throws Exception {
        mvc.perform(post("/auth/password-reset").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"provider":"email","challenge_id":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                                 "code":"012345","new_password":"short"}
                                """))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.detail", containsString("新密码")))
                .andExpect(content().string(not(containsString("short"))));
        verifyNoInteractions(methods);
        verify(logs).recordError(any(), any(), any(), any(), any(), eq("POST"), eq("/auth/password-reset"),
                eq(422), any(), any(), any(), isNull(), isNull());
    }

    @Test
    void wechatUsesSeparateBrowserCookieAndExchangesItForTheSession() throws Exception {
        when(properties.sessionDays()).thenReturn(7);
        when(methods.startWechat(null, "127.0.0.1")).thenReturn(
                new LoginMethods.WechatStart("https://open.weixin.qq.com/connect/qrconnect", "browser-proof"));
        when(methods.finishWechat("state", "browser-proof", "code")).thenReturn(
                new LoginMethods.WechatResult(false, "ok", login()));

        mvc.perform(post("/auth/wechat/start").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk())
                .andExpect(cookie().path("activity_wechat_flow", "/auth/wechat/callback"))
                .andExpect(cookie().httpOnly("activity_wechat_flow", true))
                .andExpect(cookie().secure("activity_wechat_flow", true))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("SameSite=Lax")))
                .andExpect(content().string(not(containsString("browser-proof"))));

        mvc.perform(get("/auth/wechat/callback").queryParam("state", "state").queryParam("code", "code")
                        .cookie(new Cookie("activity_wechat_flow", "browser-proof")))
                .andExpect(status().isSeeOther())
                .andExpect(redirectedUrl("/login?screen=account&wechat=ok"))
                .andExpect(cookie().maxAge("activity_wechat_flow", 0))
                .andExpect(cookie().value(AuthService.SESSION_COOKIE, "session-token"));
    }

    private static AuthService.LoginResult login() {
        return new AuthService.LoginResult(new AccountPrincipal(
                "account", "student", "Student", "", "participant", "active", "2026-10-25T10:00:00", 1), "session-token");
    }
}
