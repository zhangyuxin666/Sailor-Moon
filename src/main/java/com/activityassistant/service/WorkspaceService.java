package com.activityassistant.service;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.WorkspaceAccess;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import java.util.*;

@Service
public class WorkspaceService {
    private final JdbcTemplate db;
    private final SharedStore cache;
    private final WorkspaceAccess access;

    public WorkspaceService(JdbcTemplate db, SharedStore cache, WorkspaceAccess access) {
        this.db = db;
        this.cache = cache;
        this.access = access;
    }

    public record Scope(String id, String name, String role, List<String> roleKeys,
                        List<String> permissions, List<Map<String,Object>> pages) {}
    public record Menu(String to, String label, String icon) {}
    public record Role(@Size(max=32) String id, @NotBlank @Size(max=40) String name,
                       @Pattern(regexp="[a-z][a-z0-9_-]{1,47}") String roleKey,
                       @Min(0) @Max(9999) int sortOrder, Boolean enabled,
                       @Pattern(regexp="ALL|MEMBER|CUSTOM") String dataScope,
                       Set<@NotBlank @Size(max=32) String> classIds,
                       @NotNull Set<@NotBlank String> permissions) {}
    public record Grant(@NotBlank @Size(max=32) String account, @Size(max=32) String role,
                        Set<@NotBlank @Size(max=32) String> roleIds) {}
    public record Entry(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,40}") String code,
                        @NotBlank @Size(max=60) String label, boolean enabled, UUID version) {}

    public Map<String,Object> navigation(AccountPrincipal actor) {
        var pages = db.queryForList("select id,label,permission from workspace_menu where kind='C' order by sort_order");
        var scopes = db.query("""
                select o.id,o.name,string_agg(distinct a.role_name,'、' order by a.role_name) as roles,
                    string_agg(distinct a.role_key,',' order by a.role_key) as keys,
                    string_agg(distinct a.permission,',' order by a.permission) as codes
                from workspace_access a join organizations o on o.id=a.organization_id
                where a.account_id=? group by o.id,o.name order by o.name,o.id
                """, (rs,i) -> {
            var permissions = List.of(rs.getString("codes").split(","));
            return new Scope(rs.getString("id"),rs.getString("name"),rs.getString("roles"),
                    List.of(rs.getString("keys").split(",")),permissions,
                    pages.stream().filter(page -> permissions.contains(page.get("permission"))).toList());
        },actor.id());
        var menus = new ArrayList<Menu>();
        if (actor.isManager()) {
            menus.add(new Menu("/analytics","总览","◈"));
            menus.add(new Menu("/activity","任务管理","▣"));
            menus.add(new Menu("/search","全局搜索","⌕"));
            menus.add(new Menu("/logs","日志中心","≣"));
            menus.add(new Menu("/members","班级管理","◉"));
        } else {
            menus.add(new Menu("/portal","总览","◈"));
            menus.add(new Menu("/my-tasks","我的任务","▤"));
            menus.add(new Menu("/search","全局搜索","⌕"));
            menus.add(new Menu("/discover","发现活动","✧"));
            menus.add(new Menu("/my-notifications","变更通知","☰"));
            menus.add(new Menu("/favorites","我的收藏","✦"));
            menus.add(new Menu("/participation","签到与反馈","✓"));
        }
        if (!scopes.isEmpty()) menus.add(new Menu("/workspace", actor.isManager() ? "权限管理" : "班委工作台","▤"));
        menus.add(new Menu("/chat","班级群聊","◉"));
        menus.add(new Menu("/settings","设置","⚙"));
        return Map.of("menus",menus,"scopes",scopes,"role",actor.role());
    }

    public boolean member(AccountPrincipal actor, String org) {
        return Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from organization_members where account_id=? and organization_id=?)
                """, Boolean.class,actor.id(),org));
    }

    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:role:list')")
    public Map<String,Object> roles(AccountPrincipal actor, String org) {
        return Map.of("roles",db.queryForList("""
                select r.id,r.name,r.role_key,r.enabled,r.sort_order,r.data_scope,
                   coalesce((select string_agg(p.permission,',' order by p.sort_order)
                       from workspace_role_menu rm join workspace_menu p on p.id=rm.menu_id
                       where rm.organization_id=r.organization_id and rm.role_id=r.id),'') permissions,
                   coalesce((select string_agg(rc.class_id,',' order by rc.class_id)
                       from workspace_role_class rc where rc.organization_id=r.organization_id and rc.role_id=r.id),'') class_ids
                from workspace_roles r where r.organization_id=? order by r.sort_order,r.name
                """,org),
                "tree",db.queryForList("select * from workspace_menu where delegable order by sort_order"),
                "classes",db.queryForList("""
                    select c.id,c.name from classes c join class_organizations co on co.class_id=c.id
                    where co.organization_id=? order by c.name,c.id
                    """,org),
                "members", db.queryForList("""
                    select a.id,a.username,a.display_name,coalesce(string_agg(g.role_id,',' order by g.role_id),'') role_ids
                    from organization_members m join accounts a on a.id=m.account_id
                    left join workspace_grants g using (organization_id,account_id)
                    where m.organization_id=? and m.role='participant' and a.role='participant' and a.status='active'
                    group by a.id order by a.username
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
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,#role.id() == null ? 'system:role:add' : 'system:role:edit')")
    public void saveRole(AccountPrincipal actor, String org, Role role) {
        String id = role.id() == null ? Ids.shortId() : role.id();
        String key = role.roleKey() == null ? "role_" + id : role.roleKey();
        if (Set.of("admin","manager","participant","owner").contains(key))
            throw ApiException.badRequest("该角色标识为系统保留");
        String scope = role.dataScope() == null ? "MEMBER" : role.dataScope();
        Set<String> classes = role.classIds() == null ? Set.of() : role.classIds();
        if ("CUSTOM".equals(scope) && classes.isEmpty()) throw ApiException.badRequest("请至少选择一个班级");
        Set<String> codes = new TreeSet<>(role.permissions());
        if (codes.remove("activity.read")) codes.add("school:activity:list");
        if (codes.remove("dictionary.read")) codes.add("system:dict:list");
        if (codes.remove("dictionary.write")) codes.addAll(List.of("system:dict:add","system:dict:edit","system:dict:remove"));
        if (codes.stream().anyMatch(c -> c.startsWith("system:dict:"))) codes.add("system:dict:list");
        if (codes.isEmpty()) throw ApiException.badRequest("请至少选择一项权限");
        boolean enabled = !Boolean.FALSE.equals(role.enabled());
        if (role.id() == null) {
            db.update("""
                    insert into workspace_roles(organization_id,id,name,role_key,enabled,sort_order,data_scope)
                    values (?,?,?,?,?,?,?)
                    """,org,id,role.name().strip(),key,enabled,role.sortOrder(),scope);
        } else {
            lockRole(org,id);
            db.update("""
                    update workspace_roles set name=?,role_key=?,enabled=?,sort_order=?,data_scope=?
                    where organization_id=? and id=?
                    """,role.name().strip(),key,enabled,role.sortOrder(),scope,org,id);
            db.update("delete from workspace_role_menu where organization_id=? and role_id=?",org,id);
            db.update("delete from workspace_role_class where organization_id=? and role_id=?",org,id);
            revokeSessions(org,id);
        }
        for (String code : codes) {
            if (db.update("""
                    insert into workspace_role_menu(organization_id,role_id,menu_id)
                    select ?,?,id from workspace_menu where permission=? and delegable
                    """,org,id,code) != 1) throw ApiException.badRequest("权限码无效或不可授予");
        }
        if ("CUSTOM".equals(scope)) for (String classId : classes) {
            if (db.update("""
                    insert into workspace_role_class(organization_id,role_id,class_id)
                    select organization_id,?,class_id from class_organizations where organization_id=? and class_id=?
                    """,id,org,classId) != 1) throw ApiException.forbidden("只能选择本组织的班级");
        }
    }

    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:role:remove')")
    public void deleteRole(AccountPrincipal actor, String org, String role) {
        lockRole(org,role);
        revokeSessions(org,role);
        db.update("delete from workspace_roles where organization_id=? and id=?",org,role);
    }

    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:role:auth')")
    public void assign(AccountPrincipal actor, String org, Grant grant) {
        Set<String> ids = new TreeSet<>();
        if (grant.roleIds() != null && grant.role() != null) throw ApiException.badRequest("不能同时提交两种角色参数");
        if (grant.roleIds() != null) ids.addAll(grant.roleIds());
        else if (grant.role() != null) ids.add(grant.role());
        for (String id : ids) lockRole(org,id);
        if (db.queryForList("""
                select m.account_id from organization_members m join accounts a on m.account_id=a.id
                where m.organization_id=? and m.account_id=? and m.role='participant' and a.role='participant'
                and a.status='active' for update of m
                """,org,grant.account()).isEmpty()) throw ApiException.forbidden("只能分配本组织参与者");
        var existing = db.queryForList("select role_id from workspace_grants where organization_id=? and account_id=?",
                String.class,org,grant.account());
        if (ids.equals(new HashSet<>(existing))) return;
        for (String id : ids) {
            if (!existing.contains(id) && !Boolean.TRUE.equals(db.queryForObject(
                    "select enabled from workspace_roles where organization_id=? and id=?",Boolean.class,org,id)))
                throw ApiException.badRequest("不能分配已停用的角色");
        }
        db.update("delete from workspace_grants where organization_id=? and account_id=?",org,grant.account());
        for (String id : ids) db.update("insert into workspace_grants(organization_id,account_id,role_id) values (?,?,?)",
                org,grant.account(),id);
        db.update("delete from auth_sessions where account_id=?",grant.account());
    }

    private String namespace(String kind, String org) {
        return kind + ":" + org + ":" + db.queryForObject("""
                select coalesce((select revision::text from workspace_org_revisions
                                 where organization_id=? and kind=?),'initial')
                """, String.class,org,kind);
    }

    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'school:activity:list')")
    public List<Map<String,Object>> activities(AccountPrincipal actor, String org) {
        var ids = access.classes(actor,org,"school:activity:list");
        if (ids.isEmpty()) return List.of();
        String key = namespace("activities",org) + ":" + namespace("dictionary",org)
                + ":" + AuthService.sha256(String.join(",",ids));
        return cache.rows(key,60,() -> new NamedParameterJdbcTemplate(db).queryForList("""
                select a.id,a.title,coalesce(d.label,a.status) as status,a.created_at
                from activities a join activity_classes c on a.id=c.activity_id
                left join workspace_dictionary d on d.organization_id=c.organization_id and d.code=a.status and d.enabled
                where c.organization_id=:org and c.class_id in (:ids)
                order by a.created_at desc,a.id limit 100
                """,Map.of("org",org,"ids",ids)));
    }

    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'school:class:list')")
    public List<Map<String,Object>> classes(AccountPrincipal actor, String org) {
        var ids = access.classes(actor,org,"school:class:list");
        if (ids.isEmpty()) return List.of();
        return new NamedParameterJdbcTemplate(db).queryForList("""
                select c.id,c.name,count(cm.account_id) as member_count from classes c
                join class_organizations co on co.class_id=c.id
                left join class_members cm on cm.class_id=c.id
                where co.organization_id=:org and c.id in (:ids)
                group by c.id order by c.name,c.id
                """,Map.of("org",org,"ids",ids));
    }

    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:dict:list')")
    public List<Map<String,Object>> dictionary(AccountPrincipal actor, String org) {
        return cache.rows(namespace("dictionary",org),600,() -> db.queryForList(
                "select code,label,enabled,version::text as version from workspace_dictionary where organization_id=? order by code",org));
    }

    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:dict:add')")
    public void addEntry(AccountPrincipal actor, String org, Entry entry) {
        db.update("insert into workspace_dictionary(organization_id,code,label,enabled) values (?,?,?,?)",
                org,entry.code(),entry.label().strip(),entry.enabled());
    }

    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:dict:edit')")
    public void editEntry(AccountPrincipal actor, String org, Entry entry) {
        checkVersion(db.update("""
                update workspace_dictionary set label=?,enabled=?,version=gen_random_uuid()
                where organization_id=? and code=? and version=?
                """,entry.label().strip(),entry.enabled(),org,entry.code(),entry.version()));
    }

    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:dict:remove')")
    public void deleteEntry(AccountPrincipal actor, String org, String code, UUID version) {
        checkVersion(db.update("delete from workspace_dictionary where organization_id=? and code=? and version=?",
                org,code,version));
    }

    private void checkVersion(int changed) {
        if (changed == 0) throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,
                "字典项已变化或版本缺失，请刷新后重新操作");
    }
}
