package com.activityassistant.service;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.WorkspaceAccess;
import com.activityassistant.support.Ids;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Opt in with a migrated disposable PostgreSQL database. All fixtures roll back. */
@EnabledIfSystemProperty(named = "workspace.test.jdbc", matches = ".+")
class WorkspaceAccessDatabaseTest {
    @Test void onlyTheWritingOrganizationChangesRevisionAndRollbackRestoresIt() {
        var source = new DriverManagerDataSource(System.getProperty("workspace.test.jdbc"),
                System.getProperty("workspace.test.user","activity"),System.getProperty("workspace.test.password","activity"));
        var db = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        String first = Ids.shortId(), second = Ids.shortId();
        String sql = "select revision::text from workspace_org_revisions where organization_id=? and kind='dictionary'";
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            for (String org : java.util.List.of(first,second)) {
                db.update("insert into organizations values (?,'QA','owner','now')",org);
                db.update("insert into workspace_dictionary(organization_id,code,label,enabled) values (?,'ready','Ready',true)",org);
            }
            String prior = db.queryForObject(sql,String.class,first);
            String other = db.queryForObject(sql,String.class,second);
            Object savepoint = status.createSavepoint();
            db.update("update workspace_dictionary set enabled=false where organization_id=?",first);
            assertThat(db.queryForObject(sql,String.class,first)).isNotEqualTo(prior);
            assertThat(db.queryForObject(sql,String.class,second)).isEqualTo(other);
            status.rollbackToSavepoint(savepoint);
            assertThat(db.queryForObject(sql,String.class,first)).isEqualTo(prior);
        });
    }

    @Test void combinesOnlyDataScopesGrantedForTheRequestedPermission() {
        var source = new DriverManagerDataSource(System.getProperty("workspace.test.jdbc"),
                System.getProperty("workspace.test.user","activity"),System.getProperty("workspace.test.password","activity"));
        var db = new JdbcTemplate(source);
        var access = new WorkspaceAccess(db);
        var service = new WorkspaceService(db,new SharedStore(null,null,false),access);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            String org = Ids.shortId(), user = Ids.accountId(), own = Ids.shortId(), other = Ids.shortId();
            var actor = new AccountPrincipal(user,user,user,"","participant","active","now",0);
            db.update("insert into organizations(id,name,owner_account_id,created_at) values (?,'QA','owner','now')",org);
            db.update("""
                    insert into accounts(id,username,display_name,password_hash,role,status,created_at)
                    values (?,?,'Test','unused','participant','active','now')
                    """,user,user);
            db.update("insert into organization_members values (?,?,'participant','now')",org,user);
            db.update("insert into class_members values (?,?,'now')",own,user);
            for (String id : java.util.List.of(own,other)) {
                db.update("insert into class_organizations(class_id,organization_id) values (?,?)",id,org);
                db.update("insert into activities(id,user_id,title,raw_input,created_at) values (?,'owner','QA','','now')",id);
                db.update("insert into activity_classes(activity_id,class_id,organization_id) values (?,?,?)",id,id,org);
            }
            db.update("""
                    insert into workspace_roles(organization_id,id,name,role_key,data_scope) values
                    (?,'leader','Leader','leader','MEMBER'),(?,'summary','Summary','summary','ALL')
                    """,org,org);
            db.update("insert into workspace_grants values (?,?,'leader'),(?,?,'summary')",org,user,org,user);
            db.update("insert into workspace_role_menu values (?,'leader','activities'),(?,'summary','classes')",org,org);
            assertThat(access.hasPermi(actor,org,"system:role:auth")).isFalse();
            assertThat(access.hasPermi(actor,Ids.shortId(),"school:activity:list")).isFalse();
            assertThat(access.classes(actor,org,"school:class:list")).containsExactlyInAnyOrder(own,other);
            assertThat(service.activities(actor,org)).extracting(row -> row.get("id")).containsExactly(own);
            db.update("update workspace_roles set data_scope='CUSTOM' where organization_id=? and id='leader'",org);
            db.update("insert into workspace_role_class values (?,'leader',?)",org,other);
            assertThat(service.activities(actor,org)).extracting(row -> row.get("id")).containsExactly(other);
            db.update("update workspace_roles set enabled=false where organization_id=? and id='leader'",org);
            assertThat(access.hasPermi(actor,org,"school:activity:list")).isFalse();
            assertThat(access.hasPermi(actor,org,"school:class:list")).isTrue();
        });
    }
}
