// 验证验证码单次使用、用途区分、扫码浏览器绑定等数据库行为。

package com.activityassistant.service;

import com.activityassistant.config.AppProperties;
import com.activityassistant.config.LoginMethodProperties;
import com.activityassistant.dto.ApiModels;
import com.activityassistant.mapper.AuthMapper;
import com.activityassistant.mapper.LoginMethodMapper;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import com.activityassistant.security.PasswordHasher;
import com.activityassistant.support.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named = "login.test.jdbc", matches = ".+")
class LoginMethodsDatabaseTest {
    private static final String PASSWORD = "test-password-123";
    private static final String NEW_PASSWORD = "New-password-123";
    private final LoginProviders providers = mock(LoginProviders.class);
    private final String phone = "13" + String.format(java.util.Locale.ROOT, "%09d", new java.security.SecureRandom().nextInt(1_000_000_000));
    private final String email = "member-" + UUID.randomUUID() + "@example.test";
    private JdbcTemplate db;
    private AuthService auth;
    private LoginMethodMapper loginData;
    private LoginMethods methods;
    private String accountId;
    private String token;
    private String address;

    @BeforeEach
    void setUp() throws Exception {
        var dataSource = new DriverManagerDataSource(System.getProperty("login.test.jdbc"),
                System.getProperty("login.test.user", "activity"), System.getProperty("login.test.password", "activity"));
        db = new JdbcTemplate(dataSource);
        var app = mock(AppProperties.class);
        when(app.sessionDays()).thenReturn(7);
        var passwords = new PasswordHasher();
        var factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(dataSource);
        var factory = java.util.Objects.requireNonNull(factoryBean.getObject());
        factory.getConfiguration().addMapper(AuthMapper.class);
        factory.getConfiguration().addMapper(LoginMethodMapper.class);
        auth = new AuthService(new SqlSessionTemplate(factory).getMapper(AuthMapper.class), passwords, app, mock(AuditService.class));
        loginData = new SqlSessionTemplate(factory).getMapper(LoginMethodMapper.class);
        methods = new LoginMethods(loginData, auth, passwords, providers,
                new LoginMethodProperties("", "", "test-key", "test-secret", "test-sign", "test-template", "",
                        "smtp.example.test", 465, "test", "test-mail-secret", "test@example.test", "活动管家", false),
                new DataSourceTransactionManager(dataSource));
        address = UUID.randomUUID().toString();
        accountId = auth.createAccount("login-test-" + address.substring(0, 8), "Test Member", PASSWORD, "participant", "");
        token = auth.createSession(accountId);
    }

    @AfterEach
    void tearDown() {
        if (accountId == null) return;
        db.update("DELETE FROM auth_sessions WHERE account_id=?", accountId);
        db.update("DELETE FROM accounts WHERE id=?", accountId);
    }

    @Test
    void smsBindingChallengeCannotLogInAndLoginChallengeIsSingleUse() {
        when(providers.phoneEnabled()).thenReturn(true);
        var account = auth.findByRawToken(token).orElseThrow();
        var binding = methods.authorizeBinding(account, token, PASSWORD, address);
        String bindingId = methods.sendCode(phone, binding, address);
        var sent = ArgumentCaptor.forClass(String.class);
        verify(providers).sendPhoneCode(eq(phone), sent.capture());
        String bindingCode = sent.getValue();
        assertThatThrownBy(() -> methods.loginByPhone(bindingId, bindingCode)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> methods.resetPassword("phone", bindingId, bindingCode, NEW_PASSWORD))
                .isInstanceOf(ApiException.class);
        methods.bindPhone(bindingId, bindingCode, account, token);
        assertThat(methods.bindings(accountId)).containsEntry("bound_phone", phone.substring(0, 3) + "****" + phone.substring(7));

        assertThatThrownBy(() -> methods.sendCode(phone, null, address)).isInstanceOf(ApiException.class).hasMessageContaining("频繁");
        db.update("DELETE FROM login_method_limits WHERE bucket=?", "sms:phone:" + AuthService.sha256(phone));
        String loginId = methods.sendCode(phone, null, address);
        verify(providers, times(2)).sendPhoneCode(eq(phone), sent.capture());
        String loginCode = sent.getValue();
        String wrong = "000000".equals(loginCode) ? "111111" : "000000";
        assertThatThrownBy(() -> methods.loginByPhone(loginId, wrong)).isInstanceOf(ApiException.class);
        var login = methods.loginByPhone(loginId, loginCode);
        assertThat(auth.findByRawToken(login.token())).contains(account);
        assertThatThrownBy(() -> methods.loginByPhone(loginId, loginCode)).isInstanceOf(ApiException.class);
    }

    @Test
    void emailLoginUsesNormalizedBindingAndSingleUseCode() {
        when(providers.emailEnabled()).thenReturn(true);
        var account = auth.findByRawToken(token).orElseThrow();
        var binding = methods.authorizeBinding(account, token, PASSWORD, address);
        String bindingId = methods.sendEmailCode(email.toUpperCase(java.util.Locale.ROOT), binding, address);
        var sent = ArgumentCaptor.forClass(String.class);
        verify(providers).sendEmailCode(eq(email), sent.capture());
        String bindingCode = sent.getValue();
        assertThatThrownBy(() -> methods.loginByEmail(bindingId, bindingCode)).isInstanceOf(ApiException.class);
        methods.bindEmail(bindingId, bindingCode, account, token);
        assertThat(methods.bindings(accountId)).containsEntry("bound_email", "me***@example.test");

        db.update("DELETE FROM login_method_limits WHERE bucket=?", "email:address:" + AuthService.sha256(email));
        String loginId = methods.sendEmailCode(email, null, address);
        verify(providers, times(2)).sendEmailCode(eq(email), sent.capture());
        String loginCode = sent.getValue();
        assertThat(loginCode).matches("[0-9]{6}");
        var login = methods.loginByEmail(loginId, loginCode);
        assertThat(auth.findByRawToken(login.token())).contains(account);
        assertThatThrownBy(() -> methods.loginByEmail(loginId, loginCode)).isInstanceOf(ApiException.class);
    }

    @Test
    void unboundResetRequestsReturnChallengeIdsWithoutSendingMessages() {
        when(providers.phoneEnabled()).thenReturn(true);
        when(providers.emailEnabled()).thenReturn(true);
        assertThat(methods.sendPasswordResetCode("phone", phone, address)).matches("[0-9a-f]{32}");
        assertThat(methods.sendPasswordResetCode("email", email, address)).matches("[0-9a-f]{32}");
        verify(providers, never()).sendPhoneCode(anyString(), anyString());
        verify(providers, never()).sendEmailCode(anyString(), anyString());
        verify(providers, never()).sendPasswordResetEmail(anyString(), anyString());
    }

    @Test
    void fiveWrongResetAttemptsInvalidateTheCodeAndLeaveTheSessionIntact() {
        when(providers.phoneEnabled()).thenReturn(true);
        loginData.bindMethod(accountId, "phone", phone);
        String id = methods.sendPasswordResetCode("phone", phone, address);
        var sent = ArgumentCaptor.forClass(String.class);
        verify(providers).sendPhoneCode(eq(phone), sent.capture());
        String correct = sent.getValue();
        String wrong = "000000".equals(correct) ? "111111" : "000000";
        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> methods.resetPassword("phone", id, wrong, NEW_PASSWORD)).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> methods.resetPassword("phone", id, correct, NEW_PASSWORD)).isInstanceOf(ApiException.class);
        assertThat(auth.findByRawToken(token)).isPresent();
    }

    @ParameterizedTest
    @ValueSource(strings = {"phone", "email"})
    void resetRevokesAllSessionsAndPendingCodesAcrossBothChannels(String provider) {
        when(providers.phoneEnabled()).thenReturn(true);
        when(providers.emailEnabled()).thenReturn(true);
        loginData.bindMethod(accountId, "phone", phone);
        loginData.bindMethod(accountId, "email", email);
        var account = auth.findByRawToken(token).orElseThrow();
        String otherToken = auth.createSession(accountId);
        var sent = ArgumentCaptor.forClass(String.class);

        String loginId = methods.sendEmailCode(email, null, address);
        verify(providers).sendEmailCode(eq(email), sent.capture());
        String loginCode = sent.getValue();
        assertThatThrownBy(() -> methods.resetPassword("email", loginId, loginCode, NEW_PASSWORD)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> methods.sendPasswordResetCode("email", email, address))
                .isInstanceOf(ApiException.class).hasMessageContaining("频繁");
        db.update("DELETE FROM login_method_limits WHERE bucket=?", "email:address:" + AuthService.sha256(email));

        String phoneId = methods.sendPasswordResetCode("phone", phone, address);
        verify(providers).sendPhoneCode(eq(phone), sent.capture());
        String phoneCode = sent.getValue();
        String emailId = methods.sendPasswordResetCode("email", email, address);
        verify(providers).sendPasswordResetEmail(eq(email), sent.capture());
        String emailCode = sent.getValue();
        assertThat(phoneCode).matches("[0-9]{6}");
        assertThat(emailCode).matches("[0-9]{6}");
        assertThatThrownBy(() -> methods.loginByPhone(phoneId, phoneCode)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> methods.loginByEmail(emailId, emailCode)).isInstanceOf(ApiException.class);

        if ("phone".equals(provider)) methods.resetPassword(provider, phoneId, phoneCode, NEW_PASSWORD);
        else methods.resetPassword(provider, emailId, emailCode, NEW_PASSWORD);
        assertThat(auth.findByRawToken(token)).isEmpty();
        assertThat(auth.findByRawToken(otherToken)).isEmpty();
        assertThatThrownBy(() -> methods.resetPassword("phone", phoneId, phoneCode, PASSWORD)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> methods.resetPassword("email", emailId, emailCode, PASSWORD)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> methods.loginByEmail(loginId, loginCode)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> auth.login(new ApiModels.LoginRequest(account.username(), PASSWORD), address))
                .isInstanceOf(ApiException.class);
        var signedIn = auth.login(new ApiModels.LoginRequest(account.username(), NEW_PASSWORD), address);
        assertThat(auth.findByRawToken(signedIn.token())).contains(account);
    }

    @Test
    void wechatRequiresTheStartingBrowserAndCannotBindAfterLogout() {
        when(providers.wechatEnabled()).thenReturn(true);
        when(providers.wechatUrl(anyString())).thenAnswer(call -> call.getArgument(0));
        when(providers.wechatSubject("wechat-code")).thenReturn("app:" + UUID.randomUUID());
        var account = auth.findByRawToken(token).orElseThrow();
        var binding = methods.authorizeBinding(account, token, PASSWORD, address);
        var start = methods.startWechat(binding, address);
        assertThat(methods.finishWechat(start.url(), "0".repeat(64), "wechat-code").status()).isEqualTo("expired");
        verify(providers, never()).wechatSubject(anyString());
        assertThat(methods.finishWechat(start.url(), start.browser(), "wechat-code").status()).isEqualTo("bound");
        assertThat(methods.finishWechat(start.url(), start.browser(), "wechat-code").status()).isEqualTo("expired");

        var login = methods.startWechat(null, address);
        var result = methods.finishWechat(login.url(), login.browser(), "wechat-code");
        assertThat(auth.findByRawToken(result.login().token())).contains(account);

        var abandoned = methods.startWechat(binding, address);
        auth.logout(token);
        assertThat(methods.finishWechat(abandoned.url(), abandoned.browser(), "wechat-code").status()).isEqualTo("failed");
    }
}
