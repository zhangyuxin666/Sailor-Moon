package com.activityassistant.service;

import com.activityassistant.mapper.LogMapper;
import com.activityassistant.support.Ids;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.mybatis.spring.SqlSessionFactoryBean;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "workspace.test.jdbc", matches = ".+")
class OperationLogDatabaseTest {
    @Test void recordsAnonymousAndUnassignedRequestsAndUsesEarliestMembership() throws Exception {
        var source = new DriverManagerDataSource(System.getProperty("workspace.test.jdbc"),
                System.getProperty("workspace.test.user","activity"), System.getProperty("workspace.test.password","activity"));
        var factory = new SqlSessionFactoryBean();
        factory.setDataSource(source);
        var session = new SqlSessionTemplate(Objects.requireNonNull(factory.getObject()));
        session.getConfiguration().addMapper(LogMapper.class);
        var logs = new LogService(session.getMapper(LogMapper.class));
        var db = new JdbcTemplate(source);
        new TransactionTemplate(new DataSourceTransactionManager(source)).executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            String account = Ids.accountId(), older = Ids.shortId(), newer = Ids.shortId();
            record(logs, db, null, null);
            record(logs, db, account, null);
            db.update("INSERT INTO organizations(id,name,owner_account_id,created_at) VALUES (?,'B',?,'now'),(?,'A',?,'now')",
                    newer, account, older, account);
            db.update("""
                    INSERT INTO organization_members(organization_id,account_id,role,created_at)
                    VALUES (?,?,'manager','2026-03-01'), (?,?,'owner','2026-01-01')
                    """, newer, account, older, account);
            record(logs, db, account, older);
            db.update("DELETE FROM organization_members WHERE organization_id=? AND account_id=?", older, account);
            record(logs, db, account, newer);
        });
    }

    private void record(LogService logs, JdbcTemplate db, String account, String organization) {
        var trace = Ids.shortId();
        logs.recordOperation(trace, account, "test", "local", "GET", "/notifications", "",
                "notifications.get", "notifications", null, 200, true, 1, "test");
        var row = db.queryForMap("SELECT account_id,organization_id FROM operation_logs WHERE trace_id=?", trace);
        assertThat(row.get("account_id")).isEqualTo(account);
        assertThat(row.get("organization_id")).isEqualTo(organization);
    }
}
