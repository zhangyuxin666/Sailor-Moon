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

/** 组织工作台的业务入口。控制器提供登录身份，方法注解判断允许的动作，查询再限制能操作的数据。 */
@Service
public class WorkspaceService {
    private final JdbcTemplate db;
    private final SharedStore cache;
    private final WorkspaceAccess access;

    // 注入三种依赖。JdbcTemplate 执行参数化 SQL，SharedStore 管缓存，WorkspaceAccess 计算班级范围。
    public WorkspaceService(JdbcTemplate db, SharedStore cache, WorkspaceAccess access) {
        this.db = db;
        this.cache = cache;
        this.access = access;
    }

    // 每个组织单独返回一份授权快照。角色名用于展示，权限码用于控制按钮，pages 决定可见页签。
    public record Scope(String id, String name, String role, long workspaceVersion, List<String> roleKeys,
                        List<String> permissions, List<Map<String,Object>> pages) {}
    // 侧栏只需要路由、标题和图标。工作台内部页签另由上面的 Scope 提供。
    public record Menu(String to, String label, String icon) {}
    // 角色表单复用新增和编辑。id 为空表示新增，角色标识、排序值和数据范围由 Bean Validation 校验。
    public record Role(@Size(max=32) String id, @NotBlank @Size(max=40) String name,
                       @Pattern(regexp="[a-z][a-z0-9_-]{1,47}") String roleKey,
                       @Min(0) @Max(9999) int sortOrder, Boolean enabled,
                       @Pattern(regexp="ALL|MEMBER|CUSTOM") String dataScope,
                       Set<@NotBlank @Size(max=32) String> classIds,
                       @NotNull Set<@NotBlank String> permissions) {}
    // account 是被授权人。role 兼容旧版单角色请求，roleIds 表示本次提交的完整角色集合。
    public record Grant(@NotBlank @Size(max=32) String account, @Size(max=32) String role,
                        Set<@NotBlank @Size(max=32) String> roleIds) {}
    // code 是稳定的业务状态码，label 可变，version 是读取该行时的版本，用于并发检查。
    public record Entry(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,40}") String code,
                        @NotBlank @Size(max=60) String label, boolean enabled, UUID version) {}

    /** 登录后由 Layout 请求。先按组织汇总权限，再组合基础导航和工作台入口。 */
    public Map<String,Object> navigation(AccountPrincipal actor) {
        // M 表示目录，C 表示页面，F 表示按钮。页签只取 C，避免把按钮渲染为可跳转的页面。
        var pages = db.queryForList("select id,label,permission from workspace_menu where kind='C' order by sort_order,id");
        // workspace_access 视图已排除无效授权。按组织分组后分别去重，防止把甲组织的权限带到乙组织。
        // 最后的问号绑定当前登录账号，客户端不能通过请求参数指定另一个人的身份。
        var scopes = db.query("""
                select o.id,o.name,m.workspace_version,string_agg(distinct a.role_name,'、' order by a.role_name) as roles,
                    string_agg(distinct a.role_key,',' order by a.role_key) as keys,
                    string_agg(distinct a.permission,',' order by a.permission) as codes
                from workspace_access a join organizations o on o.id=a.organization_id
                join organization_members m on m.organization_id=a.organization_id and m.account_id=a.account_id
                where a.account_id=? group by o.id,o.name,m.workspace_version order by o.name,o.id
                """, (rs,i) -> {
            // 每行转换为一个 Scope。先拆开权限码，再保留该组织有权访问的页面，沿用数据库排序。
            var permissions = List.of(rs.getString("codes").split(","));
            return new Scope(rs.getString("id"),rs.getString("name"),rs.getString("roles"),rs.getLong("workspace_version"),
                    List.of(rs.getString("keys").split(",")),permissions,
                    pages.stream().filter(page -> permissions.contains(page.get("permission"))).toList());
        },actor.id());
        // 基础角色决定日常导航。附加角色只扩展工作台，不把班委提升为全局管理者。
        var menus = new ArrayList<Menu>();
        if (actor.isManager()) {
            menus.add(new Menu("/analytics","总览","◈"));
            menus.add(new Menu("/activity","活动管理","▣"));
            menus.add(new Menu("/assignments","作业管理","▤"));
            menus.add(new Menu("/search","全局搜索","⌕"));
            menus.add(new Menu("/logs","日志中心","≣"));
            menus.add(new Menu("/members","班级管理","◉"));
            menus.add(new Menu("/my-notifications","变更通知","☰"));
        } else {
            // 参与者保留个人任务、通知等原有入口，即使没有附加角色也能使用。
            menus.add(new Menu("/portal","总览","◈"));
            menus.add(new Menu("/my-tasks","我的任务","▤"));
            menus.add(new Menu("/search","全局搜索","⌕"));
            menus.add(new Menu("/discover","发现活动","✧"));
            menus.add(new Menu("/my-notifications","变更通知","☰"));
            menus.add(new Menu("/favorites","我的收藏","✦"));
            menus.add(new Menu("/participation","签到与反馈","✓"));
        }
        // 至少一个组织有有效授权才展示工作台。聊天、设置是两种基础身份共有的入口。
        if (scopes.stream().anyMatch(s -> !s.pages().isEmpty())) menus.add(new Menu("/workspace", "教务工作台","▤"));
        menus.add(new Menu("/chat","班级群聊","◉"));
        menus.add(new Menu("/settings","设置","⚙"));
        return Map.of("account_id",actor.id(),"menus",menus,"scopes",scopes.stream().filter(s -> !s.pages().isEmpty()).toList(),"role",actor.role());
    }

    /** 失败审计用这个查询决定记录归属。成员关系本身不能作为操作权限的证明。 */
    public boolean member(AccountPrincipal actor, String org) {
        return Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from organization_members where account_id=? and organization_id=?)
                """, Boolean.class,actor.id(),org));
    }

    // 仅角色列表权限可读取管理表单所需的数据，普通班委拿不到整份成员清单。
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:role:list')")
    public Map<String,Object> roles(AccountPrincipal actor, String org) {
        // 两个相关子查询分别聚合权限码和指定班级，避免多个菜单与多个班级直接连接产生重复组合。
        // 没有关联行时用空字符串，前端 split 函数将其还原为空数组。
        return Map.of("roles",db.queryForList("""
                select r.id,r.name,r.role_key,r.enabled,r.sort_order,r.data_scope,
                   coalesce((select string_agg(p.permission,',' order by p.sort_order)
                       from workspace_role_menu rm join workspace_menu p on p.id=rm.menu_id
                       where rm.organization_id=r.organization_id and rm.role_id=r.id),'') permissions,
                   coalesce((select string_agg(rc.class_id,',' order by rc.class_id)
                       from workspace_role_class rc where rc.organization_id=r.organization_id and rc.role_id=r.id),'') class_ids
                from workspace_roles r where r.organization_id=? order by r.sort_order,r.name
                """,org),
                // 只展示允许下放的权限节点。保存时还会再次检查 delegable，防止伪造请求。
                "tree",db.queryForList("select * from workspace_menu where delegable order by sort_order"),
                // 自定义范围的候选班级必须属于当前组织，不能从全校班级中任意选择。
                "classes",db.queryForList("""
                    select c.id,c.name from classes c join class_organizations co on co.class_id=c.id
                    where co.organization_id=? order by c.name,c.id
                    """,org),
                // 左连接保留尚未分配角色的参与者，便于首次授权。只列出启用账号并排除管理者。
                "members", db.queryForList("""
                    select a.id,a.username,a.display_name,
                        coalesce((select string_agg(co.class_id,',' order by co.class_id)
                            from class_members cm join class_organizations co on co.class_id=cm.class_id
                            where cm.account_id=a.id and co.organization_id=?),'') class_ids,
                        coalesce(string_agg(g.role_id,',' order by g.role_id),'') role_ids
                    from organization_members m join accounts a on a.id=m.account_id
                    left join workspace_grants g using (organization_id,account_id)
                    where m.organization_id=? and m.role='participant' and a.role='participant' and a.status='active'
                    group by a.id order by a.username
                    """,org,org));
    }

    /** 按组织和角色联合定位。FOR UPDATE 持有行锁直到事务结束，避免授权过程中角色被并发删除。 */
    private void lockRole(String org, String id) {
        if (db.queryForList("select id from workspace_roles where organization_id=? and id=? for update", org,id).isEmpty())
            throw ApiException.badRequest("角色不存在");
    }

    // 在角色删除前找到受影响的账号。角色调整只更新授权版本，账号会话继续有效。
    private void markRoleChanged(String org, String role) {
        db.update("""
                update organization_members set workspace_version=workspace_version+1
                where organization_id=? and account_id in (
                    select account_id from workspace_grants where organization_id=? and role_id=?)
                """,org,org,role);
    }

    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,#role.id() == null ? 'system:role:add' : 'system:role:edit')")
    public void saveRole(AccountPrincipal actor, String org, Role role) {
        // 兼容未传角色标识的旧表单，禁止占用系统角色名称，避免与内置身份混淆。
        String id = role.id() == null ? Ids.shortId() : role.id();
        String key = role.roleKey() == null ? "role_" + id : role.roleKey();
        if (Set.of("admin","manager","participant","owner").contains(key))
            throw ApiException.badRequest("该角色标识为系统保留");
        // 新角色默认只看本人所在班级。指定范围必须明确勾选班级，避免空集合被误解为全部。
        String scope = role.dataScope() == null ? "MEMBER" : role.dataScope();
        Set<String> classes = role.classIds() == null ? Set.of() : role.classIds();
        if ("CUSTOM".equals(scope) && classes.isEmpty()) throw ApiException.badRequest("请至少选择一个班级");
        // 用有序集合去重，并将旧版点号权限转换成菜单表中的权限码。
        Set<String> codes = new TreeSet<>(role.permissions());
        if (codes.remove("activity.read")) codes.add("school:activity:list");
        if (codes.remove("dictionary.read")) codes.add("system:dict:list");
        if (codes.remove("dictionary.write")) codes.addAll(List.of("system:dict:add","system:dict:edit","system:dict:remove"));
        // 字典操作依赖字典列表。后端补齐查看权限，前端即使漏传也能正确显示对应页面。
        if (codes.stream().anyMatch(c -> c.startsWith("system:dict:"))) codes.add("system:dict:list");
        if (codes.isEmpty()) throw ApiException.badRequest("请至少选择一项权限");
        // 未传 enabled 时默认启用。新增只写角色主体，后面统一维护关联表。
        boolean enabled = !Boolean.FALSE.equals(role.enabled());
        if (role.id() == null) {
            db.update("""
                    insert into workspace_roles(organization_id,id,name,role_key,enabled,sort_order,data_scope)
                    values (?,?,?,?,?,?,?)
                    """,org,id,role.name().strip(),key,enabled,role.sortOrder(),scope);
        } else {
            // 修改先锁定目标角色，防止与另一笔编辑同时重建权限关系。
            lockRole(org,id);
            db.update("""
                    update workspace_roles set name=?,role_key=?,enabled=?,sort_order=?,data_scope=?
                    where organization_id=? and id=?
                    """,role.name().strip(),key,enabled,role.sortOrder(),scope,org,id);
            // 以本次提交为准重建关联，取消勾选的项目自然移除。后续校验失败会连同授权版本一起回滚。
            db.update("delete from workspace_role_menu where organization_id=? and role_id=?",org,id);
            db.update("delete from workspace_role_class where organization_id=? and role_id=?",org,id);
            markRoleChanged(org,id);
        }
        // INSERT SELECT 只从可下放的菜单中取 ID。写入行数不是 1 表示权限码不存在或属于管理者专有权限。
        for (String code : codes) {
            if (db.update("""
                    insert into workspace_role_menu(organization_id,role_id,menu_id)
                    select ?,?,id from workspace_menu where permission=? and delegable
                    """,org,id,code) != 1) throw ApiException.badRequest("权限码无效或不可授予");
        }
        // 只有 CUSTOM 保存指定班级。用组织和班级共同查询，跨组织 ID 查不到，整次保存失败。
        if ("CUSTOM".equals(scope)) for (String classId : classes) {
            if (db.update("""
                    insert into workspace_role_class(organization_id,role_id,class_id)
                    select organization_id,?,class_id from class_organizations where organization_id=? and class_id=?
                    """,id,org,classId) != 1) throw ApiException.forbidden("只能选择本组织的班级");
        }
    }

    // 外键会级联清理授权，删除角色之前先更新成员的授权版本。
    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:role:remove')")
    public void deleteRole(AccountPrincipal actor, String org, String role) {
        lockRole(org,role);
        markRoleChanged(org,role);
        db.update("delete from workspace_roles where organization_id=? and id=?",org,role);
    }

    // 成员授权采用整组替换。角色来自管理员提交，操作者来自登录上下文，两者不能混用。
    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:role:auth')")
    public void assign(AccountPrincipal actor, String org, Grant grant) {
        // 兼容单角色与多角色输入，禁止同时提供。空集合表示撤销该成员在本组织的全部附加角色。
        Set<String> ids = new TreeSet<>();
        if (grant.roleIds() != null && grant.role() != null) throw ApiException.badRequest("不能同时提交两种角色参数");
        if (grant.roleIds() != null) ids.addAll(grant.roleIds());
        else if (grant.role() != null) ids.add(grant.role());
        // 按固定顺序锁角色，降低交叉授权时的死锁风险；再锁目标成员，串行处理同一成员的变更。
        for (String id : ids) lockRole(org,id);
        if (db.queryForList("""
                select m.account_id from organization_members m join accounts a on m.account_id=a.id
                where m.organization_id=? and m.account_id=? and m.role='participant' and a.role='participant'
                and a.status='active' for update of m
                """,org,grant.account()).isEmpty()) throw ApiException.forbidden("只能分配本组织参与者");
        // 对比数据库现有集合。重复点击保存且权限无变化时直接返回，避免无意义的刷新。
        var existing = db.queryForList("select role_id from workspace_grants where organization_id=? and account_id=?",
                String.class,org,grant.account());
        if (ids.equals(new HashSet<>(existing))) return;
        // 已绑定的停用角色允许保留或移除，禁止把停用角色新分配给其他成员。
        for (String id : ids) {
            if (!existing.contains(id) && !Boolean.TRUE.equals(db.queryForObject(
                    "select enabled from workspace_roles where organization_id=? and id=?",Boolean.class,org,id)))
                throw ApiException.badRequest("不能分配已停用的角色");
        }
        // 删除旧关联后写入新集合。事务内任意一步失败，原授权仍保留。
        db.update("delete from workspace_grants where organization_id=? and account_id=?",org,grant.account());
        for (String id : ids) db.update("insert into workspace_grants(organization_id,account_id,role_id) values (?,?,?)",
                org,grant.account(),id);
        db.update("update organization_members set workspace_version=workspace_version+1 where organization_id=? and account_id=?",
                org,grant.account());
    }

    /** V27 触发器按组织和数据类型更新版本。提交才切换缓存键，回滚不改变对外可见版本。没有记录时使用 initial。 */
    private String namespace(String kind, String org) {
        return kind + ":" + org + ":" + db.queryForObject("""
                select coalesce((select revision::text from workspace_org_revisions
                                 where organization_id=? and kind=?),'initial')
                """, String.class,org,kind);
    }

    // 活动筛选只需要班名，班级概览的授权范围可能不同。
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'school:activity:list')")
    public List<Map<String,Object>> activityClasses(AccountPrincipal actor, String org) {
        return actionClasses(actor, org, "school:activity:list");
    }

    public List<Map<String,Object>> actionClasses(AccountPrincipal actor, String org, String permission) {
        if (!permission.startsWith("school:") || !access.hasPermi(actor, org, permission))
            throw ApiException.forbidden("当前角色没有这项权限");
        var ids = access.classes(actor, org, permission);
        if (ids.isEmpty()) return List.of();
        return new NamedParameterJdbcTemplate(db).queryForList("""
                select c.id,c.name from classes c join class_organizations co on co.class_id=c.id
                where co.organization_id=:org and c.id in (:ids) order by c.name,c.id
                """,Map.of("org",org,"ids",ids));
    }

    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'school:activity:list')")
    public List<Map<String,Object>> activities(AccountPrincipal actor, String org, String classId) {
        var allowed = access.classes(actor,org,"school:activity:list");
        if (classId != null && !allowed.contains(classId)) throw ApiException.forbidden("没有该班级的活动查看权限");
        var ids = classId == null ? allowed : List.of(classId);
        if (ids.isEmpty()) return List.of();
        // 活动标题或字典名称变化都会影响列表。把两个版本及已排序的班级集合摘要放入键，隔离不同数据范围。
        String key = "labels:v2:" + namespace("activities",org) + ":" + namespace("dictionary",org)
                + ":" + AuthService.sha256(String.join(",",ids));
        // Lambda 延迟执行数据库查询，缓存命中时可以跳过。左连接只使用启用的字典项，状态码保持原值，前端按码补齐中文名称。
        // 命名参数负责展开班级列表，最多返回最近 100 条摘要，不返回报名资料。
        return cache.rows(key,60,() -> new NamedParameterJdbcTemplate(db).queryForList("""
                select a.id,a.title,a.status,d.label as status_label,a.created_at,cl.name as class_name
                from activities a join activity_classes c on a.id=c.activity_id
                left join classes cl on cl.id=c.class_id
                left join activity_public_status d on d.activity_id=a.id
                where c.organization_id=:org and c.class_id in (:ids)
                order by a.created_at desc,a.id limit 100
                """,Map.of("org",org,"ids",ids)));
    }

    // 班级概览用自己的权限码重新计算范围。能查看全组织人数的角色不能扩大活动的可见范围。
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'school:class:list')")
    public List<Map<String,Object>> classes(AccountPrincipal actor, String org) {
        var ids = access.classes(actor,org,"school:class:list");
        if (ids.isEmpty()) return List.of();
        // 左连接保留零成员班级。只统计非空成员 ID，避免空班被计作一人。
        return new NamedParameterJdbcTemplate(db).queryForList("""
                select c.id,c.name,count(cm.account_id) as member_count from classes c
                join class_organizations co on co.class_id=c.id
                left join class_members cm on cm.class_id=c.id
                where co.organization_id=:org and c.id in (:ids)
                group by c.id order by c.name,c.id
                """,Map.of("org",org,"ids",ids));
    }

    // 字典由组织共享。缓存结果保留禁用项和每行版本，以便管理者重新启用或编辑。
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:dict:list')")
    public List<Map<String,Object>> dictionary(AccountPrincipal actor, String org) {
        return cache.rows(namespace("dictionary",org),600,() -> db.queryForList(
                "select code,label,enabled,version::text as version from workspace_dictionary where organization_id=? order by code",org));
    }

    // 新增只执行 INSERT。重复状态码触发唯一约束，避免只有新增权限的人覆盖已有字典项。
    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:dict:add')")
    public void addEntry(AccountPrincipal actor, String org, Entry entry) {
        db.update("insert into workspace_dictionary(organization_id,code,label,enabled) values (?,?,?,?)",
                org,entry.code(),entry.label().strip(),entry.enabled());
    }

    // 编辑使用乐观锁。提交时同时匹配组织、状态码、旧版本，只有命中的行才写入新值并换发 UUID。
    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:dict:edit')")
    public void editEntry(AccountPrincipal actor, String org, Entry entry) {
        checkVersion(db.update("""
                update workspace_dictionary set label=?,enabled=?,version=gen_random_uuid()
                where organization_id=? and code=? and version=?
                """,entry.label().strip(),entry.enabled(),org,entry.code(),entry.version()));
    }

    // 删除也检查版本，避免旧页面误删另一位管理员用相同状态码重新创建的条目。
    @Transactional
    @PreAuthorize("@workspaceAccess.hasPermi(#actor,#org,'system:dict:remove')")
    public void deleteEntry(AccountPrincipal actor, String org, String code, UUID version) {
        checkVersion(db.update("delete from workspace_dictionary where organization_id=? and code=? and version=?",
                org,code,version));
    }

    // 更新数为零表示记录已不存在或版本未匹配。返回 409，让用户读取最新状态后再决定是否修改。
    private void checkVersion(int changed) {
        if (changed == 0) throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,
                "字典项已变化或版本缺失，请刷新后重新操作");
    }
}
