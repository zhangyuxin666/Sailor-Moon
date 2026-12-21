package com.activityassistant.service;

import com.activityassistant.mapper.ActivityGateMapper;
import com.activityassistant.mapper.RegistrationMapper;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.session.LocalCacheScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

@EnabledIfSystemProperty(named = "registration.test.jdbc", matches = ".+")
class RegistrationSnapshotDatabaseTest {
    @Test void historicalAndNewIdentitiesShareCapacityUntilCancelled() throws Exception {
        var source = new DriverManagerDataSource(System.getProperty("registration.test.jdbc"),
                System.getProperty("registration.test.user", "activity"),
                System.getProperty("registration.test.password", "activity"));
        var factoryBean = new SqlSessionFactoryBean();
        factoryBean.setDataSource(source);
        var factory = Objects.requireNonNull(factoryBean.getObject());
        factory.getConfiguration().setLocalCacheScope(LocalCacheScope.STATEMENT);
        factory.getConfiguration().addMapper(RegistrationMapper.class);
        factory.getConfiguration().addMapper(ActivityGateMapper.class);
        var session = new SqlSessionTemplate(factory);
        var gate = new ActivityGate(session.getMapper(ActivityGateMapper.class), new ObjectMapper(), null,
                mock(AuditService.class), null);
        var service = new RegistrationService(gate, session.getMapper(RegistrationMapper.class));
        var db = new JdbcTemplate(source);
        var id = UUID.randomUUID().toString().replace("-", "");
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            db.update("""
                    INSERT INTO activities(id,user_id,title,raw_input,status,created_at)
                    VALUES (?,'owner','郊游','郊游','ready','now')
                    """, id);
            db.update("""
                    INSERT INTO forms(id,activity_id,title,fields_json,capacity,created_at)
                    VALUES (?,?,'报名','[]',2,'now')
                    """, id, id);
            db.update("""
                    INSERT INTO registrations(form_id,name,contact,created_at)
                    VALUES (?,'Ａ','1 23','now')
                    """, id);
            assertThatThrownBy(() -> service.register(id,"a","123",Map.of(),null,null))
                    .isInstanceOf(ApiException.class).hasMessageContaining("已报名");
            String token = UUID.randomUUID().toString();
            var created = service.register(id,"B","456",Map.of(),"same-request",token);
            assertThat(service.register(id,"B","456",Map.of(),"same-request",token))
                    .containsEntry("idempotent",true).containsEntry("registration_id",created.get("registration_id"));
            assertThatThrownBy(() -> service.register(id,"b","456",Map.of(),null,null))
                    .isInstanceOf(ApiException.class).hasMessageContaining("已报名");
            assertThatThrownBy(() -> service.register(id,"C","789",Map.of(),null,null))
                    .isInstanceOf(ApiException.class).hasMessageContaining("名额已满");
            assertThat(service.metadata(id)).containsEntry("registration_count",2L).containsEntry("remaining",0L);

            service.cancel(id,((Number)created.get("registration_id")).longValue(),
                    (String)created.get("cancellation_token"));
            assertThat(service.register(id,"B","456",Map.of(),"same-request",token))
                    .containsEntry("idempotent",true).containsEntry("status","cancelled");
            var stats = service.stats(id,"owner");
            assertThat(stats).containsEntry("count",1L);
            assertThat(stats.get("settings")).isEqualTo(service.metadata(id));
            assertThat(service.register(id,"B","456",Map.of(),null,null)).containsEntry("status","active");
        });
    }
}
