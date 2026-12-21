package com.activityassistant.service;

import com.activityassistant.mapper.ActivityMapper;
import com.activityassistant.mapper.AnalyticsMapper;
import com.activityassistant.mapper.AuditMapper;
import com.activityassistant.mapper.BehaviorMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfSystemProperty(named = "workspace.test.jdbc", matches = ".+")
class PublicStatusDatabaseTest {
    @Test void publicStatusIsScopedReversibleAndSeparateFromWorkflow() throws Exception {
        var source = new DriverManagerDataSource(System.getProperty("workspace.test.jdbc"),
                System.getProperty("workspace.test.user","activity"),System.getProperty("workspace.test.password","activity"));
        var config = new Configuration(new Environment("test",new JdbcTransactionFactory(),source));
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        config.addMapper(ActivityMapper.class);
        config.addMapper(AnalyticsMapper.class);
        config.addMapper(AuditMapper.class);
        config.addMapper(BehaviorMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession(false)) {
            var db = new JdbcTemplate(new SingleConnectionDataSource(session.getConnection(),true));
            var mapper = session.getMapper(ActivityMapper.class);
            var audit = new AuditService(session.getMapper(AuditMapper.class),new ObjectMapper());
            var service = new ActivityService(null,mapper,null,null,null,null,null,null,null,null,null,null,audit);
            String org = Ids.shortId(), id = Ids.shortId(), account = Ids.accountId();
            var actor = new AccountPrincipal(account,account,"QA","","manager","active","now",0);
            try {
                db.update("insert into organizations values (?,'QA','owner','now')",org);
                db.update("insert into accounts(id,username,display_name,password_hash,role,status,created_at) values (?,?,'QA','unused','manager','active','now')",account,account);
                db.update("insert into organization_members values (?,?,'manager','now')",org,account);
                db.update("insert into activities(id,user_id,title,raw_input,status,created_at) values (?,?,'QA','','ready','now')",id,account);
                mapper.linkClass(id,id,org);
                db.update("insert into workspace_dictionary(organization_id,code,label,enabled) values (?,'ready','已发布',true),(?,'delayed','延期',true)",org,org);
                assertThat(mapper.statusOptions(id)).hasSize(1);
                String version = (String) mapper.statusOptions(id).get(0).get("version");
                String rev = (String) mapper.publicStatus(id).get("revision");
                assertThatThrownBy(() -> service.updatePublicStatus(id,actor,"ready",rev,version)).isInstanceOf(ApiException.class);
                assertThatThrownBy(() -> service.updatePublicStatus(id,actor,"delayed",rev,"old")).isInstanceOf(ApiException.class);
                var stranger = new AccountPrincipal("other","other","QA","","manager","active","now",0);
                assertThatThrownBy(() -> service.updatePublicStatus(id,stranger,"delayed",rev,version)).isInstanceOf(ApiException.class);
                service.updatePublicStatus(id,actor,"delayed",rev,version);
                assertThatThrownBy(() -> service.updatePublicStatus(id,actor,"",rev,null)).isInstanceOf(ApiException.class);
                assertThat(mapper.statusLabel(id,"ready")).isEqualTo("延期");
                assertThat(session.getMapper(BehaviorMapper.class).discoveryActivity(account,id))
                        .containsEntry("status","ready").containsEntry("status_label","延期").containsEntry("public_status","delayed");
                assertThat(session.getMapper(AnalyticsMapper.class).activityStatuses(new AnalyticsMapper.Scope(org,null)))
                        .singleElement().satisfies(row -> assertThat(row).containsEntry("status","delayed").containsEntry("value",1L));
                service.updatePublicStatus(id,actor,"",(String)mapper.publicStatus(id).get("revision"),null);
                assertThat(mapper.statusLabel(id,"ready")).isEqualTo("已发布");
                service.updatePublicStatus(id,actor,"delayed",(String)mapper.publicStatus(id).get("revision"),version);
                db.update("update workspace_dictionary set enabled=false where organization_id=? and code='delayed'",org);
                assertThat(mapper.statusLabel(id,"ready")).isEqualTo("已发布");
                db.update("update workspace_dictionary set enabled=true where organization_id=? and code='delayed'",org);
                assertThat(mapper.statusLabel(id,"ready")).isEqualTo("已发布");
                service.updatePublicStatus(id,actor,"delayed",(String)mapper.publicStatus(id).get("revision"),version);
                db.update("delete from workspace_dictionary where organization_id=? and code='delayed'",org);
                assertThat(mapper.statusLabel(id,"ready")).isEqualTo("已发布");
                db.update("update activities set status='finished' where id=?",id);
                assertThatThrownBy(() -> service.updatePublicStatus(id,actor,"",(String)mapper.publicStatus(id).get("revision"),null))
                        .isInstanceOf(ApiException.class);
            } finally {
                session.rollback(true);
            }
        }
    }
}
