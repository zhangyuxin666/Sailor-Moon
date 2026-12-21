package com.activityassistant.service;

import com.activityassistant.config.AppProperties;
import com.activityassistant.dto.ApiModels;
import com.activityassistant.mapper.AuthMapper;
import com.activityassistant.mapper.LogMapper;
import com.activityassistant.security.PasswordHasher;
import com.activityassistant.support.ApiException;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named = "login.test.jdbc", matches = ".+")
class LoginConnectionDatabaseTest {
    // 只提供一个连接，重现登录占住连接后又申请独立日志事务的等待。
    @Test void loginAndAuditCanShareOneConnectionWithoutNesting() throws Exception {
        try (var pool = new HikariDataSource()) {
            pool.setJdbcUrl(System.getProperty("login.test.jdbc"));
            pool.setUsername(System.getProperty("login.test.user", "activity"));
            pool.setPassword(System.getProperty("login.test.password", "activity"));
            pool.setMaximumPoolSize(1);
            pool.setConnectionTimeout(2000);
            var manager = new DataSourceTransactionManager(pool);
            var factory = new SqlSessionFactoryBean();
            factory.setDataSource(pool);
            var session = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
            session.getConfiguration().addMapper(AuthMapper.class);
            session.getConfiguration().addMapper(LogMapper.class);
            var properties = mock(AppProperties.class);
            when(properties.sessionDays()).thenReturn(7);
            var hasher = spy(new PasswordHasher());
            doAnswer(call -> {
                assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
                return call.callRealMethod();
            }).when(hasher).verify(anyString(), anyString());
            var auth = new AuthService(session.getMapper(AuthMapper.class), hasher, properties,
                    mock(AuditService.class), new TransactionTemplate(manager));
            var logs = transactional(new LogService(session.getMapper(LogMapper.class)), manager);
            auth.loginLogs(transactional(new LoginLogService(logs), manager));
            var service = transactional(auth, manager);
            var db = new JdbcTemplate(pool);
            String id = UUID.randomUUID().toString().replace("-", "");
            String name = "pool-" + id;
            db.update("""
                    INSERT INTO accounts(id,username,display_name,password_hash,role,status,created_at)
                    VALUES (?,?,'Pool test',?,'participant','active','now')
                    """, id, name, hasher.hash("pool-test-password"));
            try {
                assertThatThrownBy(() -> service.login(new ApiModels.LoginRequest(name, "wrong"), "local", "test"))
                        .isInstanceOf(ApiException.class).hasMessageContaining("用户名或密码错误");
                assertThat(db.queryForObject("SELECT count(*) FROM auth_sessions WHERE account_id=?", Integer.class, id)).isZero();
                var result = service.login(new ApiModels.LoginRequest(name, "pool-test-password"), "local", "test");
                assertThat(service.findByRawToken(result.token())).isPresent();
                assertThat(db.queryForList("SELECT success FROM login_logs WHERE account_id=? ORDER BY id", Boolean.class, id))
                        .containsExactly(false, true);
            } finally {
                db.update("DELETE FROM auth_sessions WHERE account_id=?", id);
                db.update("DELETE FROM login_logs WHERE account_id=?", id);
                db.update("DELETE FROM accounts WHERE id=?", id);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T transactional(T target, DataSourceTransactionManager manager) {
        var factory = new ProxyFactory(target);
        var interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(manager);
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        factory.addAdvice(interceptor);
        return (T)factory.getProxy();
    }
}
