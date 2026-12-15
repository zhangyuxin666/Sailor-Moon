package com.activityassistant.service;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Service
public class WorkspaceService {
    public static final String ADMIN = "role.manage", READ = "activity.read",
            DICT = "dictionary.read", WRITE = "dictionary.write";
    private static final Set<String> GRANTABLE = Set.of(READ, DICT, WRITE);
    private final JdbcTemplate db;
    private final SharedStore cache;

    public WorkspaceService(JdbcTemplate db, SharedStore cache) {
        this.db = db;
        this.cache = cache;
    }

    public record Scope(String id, String name, String role, Set<String> permissions) {}
    public record Menu(String to, String label, String icon) {}
    public record Role(@Size(max=32) String id, @NotBlank @Size(max=40) String name,
                       @NotNull Set<@NotBlank String> permissions) {}
    public record Grant(@NotBlank @Size(max=32) String account, @Size(max=32) String role) {}
    public record Entry(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,40}") String code,
                        @NotBlank @Size(max=60) String label, boolean enabled) {}

    private List<Scope> scopes(AccountPrincipal actor) {
        return db.query("""
                select o.id,o.name,m.role,r.name as custom,r.permissions
                from organization_members m join organizations o on m.organization_id=o.id
                left join workspace_grants g using (organization_id,account_id)
                left join workspace_roles r on r.organization_id=m.organization_id and r.id=g.role_id
                where m.account_id=? and (m.role in ('owner','manager') or r.id is not null)
                order by o.name,o.id
                """, (rs,i) -> {
            boolean admin = actor.isManager() && Set.of("owner","manager").contains(rs.getString("role"));
            String codes = rs.getString("permissions");
            Set<String> permissions = new TreeSet<>();
            if (admin) permissions.addAll(Set.of(ADMIN, READ, DICT, WRITE));
            else if (codes != null && !codes.isBlank()) {
                permissions.addAll(Arrays.asList(codes.split(",")));
                permissions.retainAll(GRANTABLE);
                if (permissions.contains(WRITE)) permissions.add(DICT);
            }
            return new Scope(rs.getString("id"), rs.getString("name"),
                    admin ? "组织管理员" : rs.getString("custom"), permissions);
        }, actor.id()).stream().filter(scope -> !scope.permissions().isEmpty()).toList();
    }

    public Map<String,Object> navigation(AccountPrincipal actor) {
        var scopes = scopes(actor);
        var menus = new ArrayList<Menu>();
        if (actor.isManager()) {
            menus.add(new Menu("/analytics","总览","◈"));
            menus.add(new Menu("/activity","任务管理","▣"));
            menus.add(new Menu("/search","全局搜索","⌕"));
            menus.add(new Menu("/logs","日志中心","≣"));
            menus.add(new Menu("/members","班级管理","◉"));
        } else {
            menus.add(new Menu("/portal","总览","◈"));
            menus.add(new Menu("/assignments","作业与待办","▤"));
            menus.add(new Menu("/activity-tasks","活动任务","▣"));
            menus.add(new Menu("/my-notifications","变更通知","☰"));
            menus.add(new Menu("/favorites","我的收藏","✦"));
            menus.add(new Menu("/participation","签到与反馈","✓"));
        }
        if (!scopes.isEmpty()) menus.add(new Menu("/workspace", actor.isManager() ? "权限与字典" : "班委工作台","▤"));
        menus.add(new Menu("/chat","班级群聊","◉"));
        menus.add(new Menu("/settings","设置","⚙"));
        return Map.of("menus",menus,"scopes",scopes,"role",actor.role());
    }

    public boolean member(AccountPrincipal actor, String org) {
        return Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from organization_members where account_id=? and organization_id=?)
                """, Boolean.class,actor.id(),org));
    }

    private void require(AccountPrincipal actor, String org, String code) {
        if (scopes(actor).stream().noneMatch(scope -> scope.id().equals(org) && scope.permissions().contains(code)))
            throw ApiException.forbidden("没有该组织的操作权限");
    }

    public Map<String,Object> roles(AccountPrincipal actor, String org) {
        require(actor,org,ADMIN);
        return Map.of("roles",db.queryForList("select id,name,permissions from workspace_roles where organization_id=? order by name",org),
                "members", db.queryForList("""
                    select a.id,a.username,a.display_name,g.role_id from organization_members m
                    join accounts a on a.id=m.account_id left join workspace_grants g using (organization_id,account_id)
                    where m.organization_id=? and m.role='participant' and a.status='active' order by a.username
                    """,org));
    }

    private void lockRole(String org, String id) {
        if (db.queryForList("select id from workspace_roles where organization_id=? and id=? for update", org,id).isEmpty())
            throw ApiException.badRequest("角色不存在");
    }

    private void revokeSessions(String org, String role) {
        db.update("""
                delete from auth_sessions where account_id in
                (select account_id from workspace_grants where organization_id=? and role_id=?)
                """,org,role);
    }

    @Transactional
    public void saveRole(AccountPrincipal actor, String org, Role role) {
        require(actor,org,ADMIN);
        if (!GRANTABLE.containsAll(role.permissions())) throw ApiException.badRequest("权限码无效");
        String codes = String.join(",", new TreeSet<>(role.permissions()));
        if (role.id() == null) {
            db.update("insert into workspace_roles(organization_id,id,name,permissions) values (?,?,?,?)",
                    org,Ids.shortId(),role.name().strip(),codes);
        } else {
            lockRole(org,role.id());
            db.update("update workspace_roles set name=?,permissions=? where organization_id=? and id=?",
                    role.name().strip(),codes,org,role.id());
            revokeSessions(org,role.id());
        }
    }

    @Transactional
    public void deleteRole(AccountPrincipal actor, String org, String role) {
        require(actor,org,ADMIN);
        lockRole(org,role);
        revokeSessions(org,role);
        db.update("delete from workspace_roles where organization_id=? and id=?",org,role);
    }

    @Transactional
    public void assign(AccountPrincipal actor, String org, Grant grant) {
        require(actor,org,ADMIN);
        if (grant.role() != null) lockRole(org,grant.role());
        if (db.queryForList("""
                select account_id from organization_members where organization_id=? and account_id=?
                and role='participant' for update
                """,org,grant.account()).isEmpty()) throw ApiException.forbidden("只能分配本组织参与者");
        db.update("delete from workspace_grants where organization_id=? and account_id=?",org,grant.account());
        if (grant.role() != null) db.update("insert into workspace_grants(organization_id,account_id,role_id) values (?,?,?)",
                org,grant.account(),grant.role());
        db.update("delete from auth_sessions where account_id=?",grant.account());
    }

    private String namespace(String kind, String org) {
        return kind + ":" + org + ":" + db.queryForObject(
                "select revision::text from workspace_revisions where kind=?", String.class,kind);
    }

    public List<Map<String,Object>> activities(AccountPrincipal actor, String org) {
        require(actor,org,READ);
        return cache.rows(namespace("activities",org) + ":" + namespace("dictionary",org),60,() -> db.queryForList("""
                select a.id,a.title,coalesce(d.label,a.status) as status,a.created_at
                from activities a join activity_classes c on a.id=c.activity_id
                left join workspace_dictionary d on d.organization_id=c.organization_id and d.code=a.status and d.enabled
                where c.organization_id=? order by a.created_at desc limit 100
                """,org));
    }

    public List<Map<String,Object>> dictionary(AccountPrincipal actor, String org) {
        require(actor,org,DICT);
        return cache.rows(namespace("dictionary",org),600,() -> db.queryForList(
                "select code,label,enabled from workspace_dictionary where organization_id=? order by code",org));
    }

    @Transactional
    public void saveEntry(AccountPrincipal actor, String org, Entry entry) {
        require(actor,org,WRITE);
        db.update("""
                insert into workspace_dictionary(organization_id,code,label,enabled) values (?,?,?,?)
                on conflict (organization_id,code) do update set label=excluded.label,enabled=excluded.enabled
                """,org,entry.code(),entry.label().strip(),entry.enabled());
    }

    @Transactional
    public void deleteEntry(AccountPrincipal actor, String org, String code) {
        require(actor,org,WRITE);
        db.update("delete from workspace_dictionary where organization_id=? and code=?",org,code);
    }
}
