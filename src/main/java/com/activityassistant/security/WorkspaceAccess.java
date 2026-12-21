package com.activityassistant.security;

import com.activityassistant.support.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.List;

// 组件名对应权限表达式中的 @workspaceAccess。Spring Security 在调用受保护方法前解析表达式。
@Component("workspaceAccess")
public class WorkspaceAccess {
    private final JdbcTemplate db;

    // 用 Spring 管理的 JDBC 连接访问 PostgreSQL，问号参数由驱动绑定。
    public WorkspaceAccess(JdbcTemplate db) {
        this.db = db;
    }

    // 先检查身份，再用组织、账号、权限码查有效授权视图。EXISTS 只需要找到一条满足条件的授权。
    public boolean hasPermi(AccountPrincipal actor, String org, String permission) {
        return actor != null && Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from workspace_access
                    where organization_id=? and account_id=? and permission=?)
                """,Boolean.class,org,actor.id(),permission));
    }

    // 判断单个操作时使用与班级选择器相同的范围，不能拿其他权限的可见班级替代。
    public boolean hasClass(AccountPrincipal actor, String org, String classId, String permission) {
        return actor != null && classId != null && !classId.isBlank()
                && permission.startsWith("school:") && classes(actor, org, permission).contains(classId);
    }

    public void requireClass(AccountPrincipal actor, String org, String classId, String permission) {
        if (!hasClass(actor, org, classId, permission)) {
            throw ApiException.forbidden("你没有在这个班级执行此操作的权限");
        }
    }

    /** 同一账号可以用一个角色看全组织班级概览，用另一个角色只看本班活动。两个范围按权限码分别计算。 */
    public List<String> classes(AccountPrincipal actor, String org, String permission) {
        // 外层限定组织，内层只考察授予当前操作的角色。ALL 覆盖本组织，MEMBER 查询实际成员关系，
        // CUSTOM 必须匹配同一角色的指定班级。EXISTS 实现并集，排序保证相同范围生成稳定缓存键。
        return db.queryForList("""
                select co.class_id from class_organizations co
                where co.organization_id=? and exists (
                    select 1 from workspace_access a
                    where a.organization_id=co.organization_id and a.account_id=? and a.permission=?
                    and (a.data_scope='ALL'
                    or (a.data_scope='MEMBER' and exists (
                        select 1 from class_members cm where cm.class_id=co.class_id and cm.account_id=a.account_id))
                    or (a.data_scope='CUSTOM' and exists (
                        select 1 from workspace_role_class rc where rc.class_id=co.class_id
                        and rc.organization_id=a.organization_id and rc.role_id=a.role_id))))
                order by co.class_id
                """,String.class,org,actor.id(),permission);
    }
}
