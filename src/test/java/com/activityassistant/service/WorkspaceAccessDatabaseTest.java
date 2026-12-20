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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 仅在指定测试库地址时执行。需要已具备工作台表、授权视图和版本触发器的隔离 PostgreSQL，测试数据随事务回滚。
@EnabledIfSystemProperty(named = "workspace.test.jdbc", matches = ".+")
class WorkspaceAccessDatabaseTest {
    // 确认一个组织修改字典不会改变另一个组织的版本，且撤销业务写入时版本也恢复。
    @Test void onlyTheWritingOrganizationChangesRevisionAndRollbackRestoresIt() {
        var source = new DriverManagerDataSource(System.getProperty("workspace.test.jdbc"),
                System.getProperty("workspace.test.user","activity"),System.getProperty("workspace.test.password","activity"));
        var db = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        // 给两个组织生成不同 ID，后续只查询各自的字典缓存版本。
        String first = Ids.shortId(), second = Ids.shortId();
        String sql = "select revision::text from workspace_org_revisions where organization_id=? and kind='dictionary'";
        tx.executeWithoutResult(status -> {
            // 标记整个事务最终回滚，保留本轮读写可见性，同时不污染下一轮测试。
            status.setRollbackOnly();
            // 两个组织使用相同的状态码，证明组织 ID 是隔离维度。
            for (String org : java.util.List.of(first,second)) {
                db.update("insert into organizations values (?,'QA','owner','now')",org);
                db.update("insert into workspace_dictionary(organization_id,code,label,enabled) values (?,'ready','Ready',true)",org);
            }
            String prior = db.queryForObject(sql,String.class,first);
            String other = db.queryForObject(sql,String.class,second);
            // 设置保存点后修改第一个组织，比较两个版本，随后回滚到保存点再次检查。
            Object savepoint = status.createSavepoint();
            db.update("update workspace_dictionary set enabled=false where organization_id=?",first);
            assertThat(db.queryForObject(sql,String.class,first)).isNotEqualTo(prior);
            assertThat(db.queryForObject(sql,String.class,second)).isEqualTo(other);
            status.rollbackToSavepoint(savepoint);
            assertThat(db.queryForObject(sql,String.class,first)).isEqualTo(prior);
        });
    }

    // 模拟一人兼任班委与统计员，验证不同操作的可见范围不互相扩大。
    @Test void combinesOnlyDataScopesGrantedForTheRequestedPermission() {
        var source = new DriverManagerDataSource(System.getProperty("workspace.test.jdbc"),
                System.getProperty("workspace.test.user","activity"),System.getProperty("workspace.test.password","activity"));
        var db = new JdbcTemplate(source);
        // 直接构造权限组件与服务，禁用 Redis 以便观察真实 SQL。此测试不经过 Spring 方法代理。
        var access = new WorkspaceAccess(db);
        var service = new WorkspaceService(db,new SharedStore(null,null,false),access);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            // 构造一个参与者、两个班级，并且只把参与者加入第一个班级。
            String org = Ids.shortId(), user = Ids.accountId(), own = Ids.shortId(), other = Ids.shortId();
            var actor = new AccountPrincipal(user,user,user,"","participant","active","now",0);
            db.update("insert into organizations(id,name,owner_account_id,created_at) values (?,'QA','owner','now')",org);
            db.update("""
                    insert into accounts(id,username,display_name,password_hash,role,status,created_at)
                    values (?,?,'Test','unused','participant','active','now')
                    """,user,user);
            db.update("insert into organization_members values (?,?,'participant','now')",org,user);
            db.update("insert into class_members values (?,?,'now')",own,user);
            // 每个班各放一条活动，用相同的 ID 作为测试标识，让断言能够直接指出来自哪个班。
            for (String id : java.util.List.of(own,other)) {
                db.update("insert into classes(id,name,manager_id,created_at) values (?,?,'owner','now')",id,id);
                db.update("insert into class_organizations(class_id,organization_id) values (?,?)",id,org);
                db.update("insert into activities(id,user_id,title,raw_input,created_at) values (?,'owner','QA','','now')",id);
                db.update("insert into activity_classes(activity_id,class_id,organization_id) values (?,?,?)",id,id,org);
            }
            // 班委只能看本人所在班级的活动，统计员能看组织内全部班级的概览。
            db.update("""
                    insert into workspace_roles(organization_id,id,name,role_key,data_scope) values
                    (?,'leader','Leader','leader','MEMBER'),(?,'summary','Summary','summary','ALL')
                    """,org,org);
            db.update("insert into workspace_grants values (?,?,'leader'),(?,?,'summary')",org,user,org,user);
            db.update("insert into workspace_role_menu values (?,'leader','activities'),(?,'summary','classes')",org,org);
            // 先排除管理员权限和其他组织，再分别检查班级列表与活动列表，防止跨权限合并。
            assertThat(access.hasPermi(actor,org,"system:role:auth")).isFalse();
            assertThat(access.hasPermi(actor,Ids.shortId(),"school:activity:list")).isFalse();
            assertThat(access.classes(actor,org,"school:class:list")).containsExactlyInAnyOrder(own,other);
            assertThat(service.activities(actor,org,null)).extracting(row -> row.get("id")).containsExactly(own);
            assertThat(service.activityClasses(actor,org)).extracting(row -> row.get("id")).containsExactly(own);
            assertThat(service.activities(actor,org,own)).extracting(row -> row.get("class_name")).containsExactly(own);
            var members = (java.util.List<?>) service.roles(actor,org).get("members");
            assertThat(members).hasSize(1);
            assertThat(((java.util.Map<?,?>) members.get(0)).get("class_ids")).isEqualTo(own);
            assertThatThrownBy(() -> service.activities(actor,org,other))
                    .isInstanceOf(com.activityassistant.support.ApiException.class);
            // 把活动权限改为指定另一个班。此时即使本人仍在原班，活动范围也应随授权改变。
            db.update("update workspace_roles set data_scope='CUSTOM' where organization_id=? and id='leader'",org);
            db.update("insert into workspace_role_class values (?,'leader',?)",org,other);
            assertThat(service.activities(actor,org,null)).extracting(row -> row.get("id")).containsExactly(other);
            // 停用班委角色只影响活动权限，统计员的班级概览权限继续有效。
            db.update("update workspace_roles set enabled=false where organization_id=? and id='leader'",org);
            assertThat(access.hasPermi(actor,org,"school:activity:list")).isFalse();
            assertThat(access.hasPermi(actor,org,"school:class:list")).isTrue();
        });
    }
}
