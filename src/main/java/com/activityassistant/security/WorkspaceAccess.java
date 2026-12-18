package com.activityassistant.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.util.List;

@Component("workspaceAccess")
public class WorkspaceAccess {
    private final JdbcTemplate db;

    public WorkspaceAccess(JdbcTemplate db) {
        this.db = db;
    }

    public boolean hasPermi(AccountPrincipal actor, String org, String permission) {
        return actor != null && Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from workspace_access
                    where organization_id=? and account_id=? and permission=?)
                """,Boolean.class,org,actor.id(),permission));
    }

    public List<String> classes(AccountPrincipal actor, String org, String permission) {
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
