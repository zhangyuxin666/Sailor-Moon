# 工作台数据库 SQL 逐块中文注释

这里按迁移顺序讲解工作台相关脚本。每段 SQL 前的中文注释都解释它解决的问题。保留原始迁移文件的字节和文件名，避免改变已经入库的 Flyway 校验和。以下代码供阅读，请勿在已有数据库中重复执行。

## 答辩先看这三处

| 老师问什么 | 从哪里开始回答 |
| --- | --- |
| 为什么同一人能兼任多个角色？ | V26 把成员授权表的主键从“组织、账号”扩为“组织、账号、角色”。 |
| 能看全组织人数，为什么不能看全组织活动？ | V26 的视图保留每个角色的权限码和数据范围，Java 查询先按本次权限码筛选，再合并符合条件的班级。 |
| 为什么两位老师不能同时覆盖字典？为什么改完缓存也能更新？ | V27 的行版本负责检测旧表单，组织版本负责让后续查询改用新缓存键。这是两个不同的判断。 |

## V25 建立组织角色、字典和私密联系方式

[打开原始迁移文件](../src/main/resources/db/migration/V25__workspace_access.sql)

```sql
-- 旧版角色按组织隔离，同一组织内名称不能重复。permissions 暂以文本记录，下一版会迁移到关联表。
CREATE TABLE workspace_roles (
    organization_id varchar(32) REFERENCES organizations(id) ON DELETE CASCADE,
    id varchar(32) NOT NULL,
    name varchar(40) NOT NULL,
    permissions text NOT NULL,
    PRIMARY KEY (organization_id,id),
    UNIQUE (organization_id,name)
);

-- 旧主键只允许一个账号在同一组织拥有一个角色。两个联合外键同时限定组织，避免关联其他组织的角色。
-- 成员或角色删除时，ON DELETE CASCADE 同步删除这些失去依赖的授权。
CREATE TABLE workspace_grants (
    organization_id varchar(32),
    account_id varchar(32),
    role_id varchar(32) NOT NULL,
    PRIMARY KEY (organization_id,account_id),
    FOREIGN KEY (organization_id,account_id) REFERENCES organization_members ON DELETE CASCADE,
    FOREIGN KEY (organization_id,role_id) REFERENCES workspace_roles ON DELETE CASCADE
);

-- 字典以组织和状态码共同定位。两个组织可为相同状态码设置不同名称。停用时保留记录，供后续恢复。
CREATE TABLE workspace_dictionary (
    organization_id varchar(32) REFERENCES organizations(id) ON DELETE CASCADE,
    code varchar(40),
    label varchar(60) NOT NULL,
    enabled boolean NOT NULL,
    PRIMARY KEY (organization_id,code)
);

-- 账号 ID 是主键，每人至多保存一份紧急联系电话。列中存放 AES-GCM 加密后的编码结果。
CREATE TABLE private_contacts (
    account_id varchar(32) PRIMARY KEY REFERENCES accounts(id) ON DELETE CASCADE,
    ciphertext text NOT NULL
);

-- 按用途保存加密后的表单私钥。节点使用同一数据密钥还原私钥，浏览器只能取得对应公钥。
CREATE TABLE workspace_keys (purpose text PRIMARY KEY, ciphertext text NOT NULL);

-- 早期缓存按数据类型共享版本。V27 用组织级版本替换这一机制，阅读当前代码时以 V27 为准。
CREATE TABLE workspace_revisions (kind text PRIMARY KEY, revision uuid NOT NULL DEFAULT gen_random_uuid());
INSERT INTO workspace_revisions(kind) VALUES ('activities'), ('dictionary');

-- TG_ARGV[0] 是创建触发器时传入的数据类型。数据库写入和版本更新都在同一事务中完成。
CREATE FUNCTION workspace_invalidate() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE workspace_revisions SET revision=gen_random_uuid() WHERE kind=TG_ARGV[0];
    RETURN NULL;
END $$;

-- 活动写入后更新活动版本。FOR EACH STATEMENT 表示每条 SQL 触发一次。
CREATE TRIGGER activity_cache AFTER INSERT OR UPDATE OR DELETE ON activities
FOR EACH STATEMENT EXECUTE FUNCTION workspace_invalidate('activities');

-- 重新关联班级也会影响可见活动，因此需要更新同一类版本。
CREATE TRIGGER class_cache AFTER INSERT OR UPDATE OR DELETE ON activity_classes
FOR EACH STATEMENT EXECUTE FUNCTION workspace_invalidate('activities');

-- 字典变化影响列表和活动状态的显示名称，活动缓存键也包含字典版本。
CREATE TRIGGER dictionary_cache AFTER INSERT OR UPDATE OR DELETE ON workspace_dictionary
FOR EACH STATEMENT EXECUTE FUNCTION workspace_invalidate('dictionary');

-- 注销使用状态标记，账号行仍存在，因此单靠删除外键无法清掉电话。这里按新行中的账号 ID 主动删除。
CREATE FUNCTION clear_private_contact() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    DELETE FROM private_contacts WHERE account_id=NEW.id;
    RETURN NEW;
END $$;

-- 只在更新状态且新状态为 deleted 时执行个人信息清理。
CREATE TRIGGER account_contact AFTER UPDATE OF status ON accounts
FOR EACH ROW WHEN (NEW.status='deleted') EXECUTE FUNCTION clear_private_contact();
```

## V26 多角色、菜单树与数据范围

[打开原始迁移文件](../src/main/resources/db/migration/V26__organization_rbac.sql)

```sql
-- parent_id 自引用还原目录树。M 是目录、C 是页面、F 是操作。permission 与 Java 服务的权限码对应。
CREATE TABLE workspace_menu (
    id varchar(32) PRIMARY KEY,
    parent_id varchar(32) REFERENCES workspace_menu(id),
    kind char(1) NOT NULL CHECK (kind IN ('M','C','F')),
    label varchar(50) NOT NULL,
    permission varchar(80) UNIQUE,
    sort_order integer NOT NULL,
    delegable boolean NOT NULL
);

-- 初始化菜单目录和权限。最后一个字段 delegable 决定是否允许管理员把该权限授予自定义角色。
INSERT INTO workspace_menu VALUES

    -- 系统管理组的最后一列为 false，防止班委获得角色维护和给他人授权的能力。
    ('system', NULL, 'M','权限管理',NULL,10,false),
    ('roles','system','C','角色管理','system:role:list',11,false),
    ('role_add','roles','F','新增角色','system:role:add',12,false),
    ('role_edit','roles','F','修改角色','system:role:edit',13,false),
    ('role_remove','roles','F','删除角色','system:role:remove',14,false),
    ('members','system','C','成员授权','system:role:auth',15,false),

    -- 班级事务下的活动与概览是两种独立权限，各自按对应角色的范围筛选班级。
    ('school', NULL,'M','班级事务',NULL,20,true),
    ('activities','school','C','组织活动','school:activity:list',21,true),
    ('classes','school','C','班级概览','school:class:list',22,true),

    -- 字典查看与新增、编辑、删除分别登记。前端展示按钮，后端各方法单独检查。
    ('settings',NULL,'M','工作台设置',NULL,30,true),
    ('dictionary','settings','C','活动状态字典','system:dict:list',31,true),
    ('dict_add','dictionary','F','新增','system:dict:add',32,true),
    ('dict_edit','dictionary','F','编辑与停用','system:dict:edit',33,true),
    ('dict_remove','dictionary','F','删除','system:dict:remove',34,true);

-- 先扩充角色字段。迁移旧记录时保留原来的组织范围，避免把现有使用者意外限制到本人班级。
ALTER TABLE workspace_roles
    ADD COLUMN role_key varchar(48),
    ADD COLUMN enabled boolean NOT NULL DEFAULT true,
    ADD COLUMN sort_order integer NOT NULL DEFAULT 0,
    ADD COLUMN data_scope varchar(12) NOT NULL DEFAULT 'ALL' CHECK (data_scope IN ('ALL','MEMBER','CUSTOM'));

-- 从已有角色 ID 生成权限字符，再增加非空和组织内唯一约束，避免存量数据违反新约束。
UPDATE workspace_roles SET role_key='role_' || id;
ALTER TABLE workspace_roles ALTER COLUMN role_key SET NOT NULL,
    ADD UNIQUE(organization_id,role_key);

-- 把角色 ID 纳入主键。同一账号可以兼任多个角色，同一个角色仍不能被重复授予。
ALTER TABLE workspace_grants DROP CONSTRAINT workspace_grants_pkey,
    ADD PRIMARY KEY (organization_id,account_id,role_id);

-- 按组织和角色定位关联账号，方便角色变更时通知这些成员的在线设备更新权限。
CREATE INDEX workspace_grants_by_role ON workspace_grants(organization_id,role_id);

-- 每条记录只表达某组织中的一个角色拥有一个菜单节点。复合主键阻止重复关联。
CREATE TABLE workspace_role_menu (
    organization_id varchar(32),
    role_id varchar(32),
    menu_id varchar(32) REFERENCES workspace_menu(id),
    PRIMARY KEY(organization_id,role_id,menu_id),
    FOREIGN KEY(organization_id,role_id) REFERENCES workspace_roles ON DELETE CASCADE
);

-- 给组织和班级的联合外键提供唯一约束。只有本组织已有的班级关系才能作为指定范围。
ALTER TABLE class_organizations ADD UNIQUE(organization_id,class_id);

-- 只为 CUSTOM 范围存储选中的班级。角色或班级归属删除后自动清理相关记录。
CREATE TABLE workspace_role_class (
    organization_id varchar(32),
    role_id varchar(32),
    class_id varchar(32),
    PRIMARY KEY(organization_id,role_id,class_id),
    FOREIGN KEY(organization_id,role_id) REFERENCES workspace_roles ON DELETE CASCADE,
    FOREIGN KEY(organization_id,class_id) REFERENCES class_organizations(organization_id,class_id) ON DELETE CASCADE
);

-- 拆分并精确匹配旧权限名。旧版字典写入涵盖多项操作，迁移后拆到不同按钮，DISTINCT 防止重复写入。
INSERT INTO workspace_role_menu
SELECT DISTINCT r.organization_id,r.id,m.id
FROM workspace_roles r CROSS JOIN workspace_menu m
WHERE (m.id='activities' AND 'activity.read'=ANY(string_to_array(r.permissions,',')))
   OR (m.id='dictionary' AND 'dictionary.read'=ANY(string_to_array(r.permissions,',')))
   OR (m.id IN ('dictionary','dict_add','dict_edit','dict_remove')
       AND 'dictionary.write'=ANY(string_to_array(r.permissions,',')));

-- 关联迁移完成后才移除旧权限文本。今后新增角色默认使用 MEMBER，已有记录的值保持不变。
ALTER TABLE workspace_roles DROP COLUMN permissions;
ALTER TABLE workspace_roles ALTER COLUMN data_scope SET DEFAULT 'MEMBER';

-- 有效授权视图保留组织、账号、角色、范围和权限的对应关系。后端按目标组织及具体权限查询。
CREATE VIEW workspace_access AS

-- 第一支要求账号启用、基础身份为管理者、在该组织还是所有者或管理者。只在该组织展开全部非空权限码。
SELECT m.organization_id,m.account_id,'admin'::varchar AS role_key,'组织管理员'::varchar AS role_name,
       NULL::varchar AS role_id,'ALL'::varchar AS data_scope,p.permission
FROM organization_members m JOIN accounts a ON a.id=m.account_id CROSS JOIN workspace_menu p
WHERE m.role IN ('owner','manager') AND a.role='manager' AND a.status='active' AND p.permission IS NOT NULL

-- 第二支从成员授权出发，逐级关联角色、成员、账号、角色菜单和权限节点。保留不同角色的独立范围。
UNION ALL
SELECT g.organization_id,g.account_id,r.role_key,r.name,r.id,r.data_scope,p.permission
FROM workspace_grants g JOIN workspace_roles r ON r.organization_id=g.organization_id AND r.id=g.role_id

-- 同时匹配账号和组织，避免另一组织中的成员关系被误用。
JOIN organization_members m ON m.organization_id=g.organization_id AND m.account_id=g.account_id
JOIN accounts a ON a.id=g.account_id
JOIN workspace_role_menu rm ON rm.organization_id=g.organization_id AND rm.role_id=g.role_id
JOIN workspace_menu p ON p.id=rm.menu_id

-- 停用角色与不可下放节点从结果中排除。停用不会删除原授权，重新启用后可以恢复。
WHERE r.enabled AND p.delegable AND p.permission IS NOT NULL AND m.role='participant'
  AND a.status='active' AND a.role='participant';
```

## V27 并发编辑、密文重放保护与缓存失效

[打开原始迁移文件](../src/main/resources/db/migration/V27__workspace_versions.sql)

```sql
-- 每条字典记录获得独立 UUID。WorkspaceService.editEntry 使用旧版本作为条件，更新成功时换发新 UUID。
-- 删除并重建同名记录也会得到不同版本，旧页面不能误删新记录。
ALTER TABLE workspace_dictionary ADD COLUMN version uuid NOT NULL DEFAULT gen_random_uuid();

-- 已保存的电话版本从 1 开始。没有记录时接口返回 0，表示首次插入。后续每次有效修改都将版本加一。
ALTER TABLE private_contacts ADD COLUMN version bigint NOT NULL DEFAULT 1 CHECK (version > 0);

-- 先卸载 V25 的旧触发器，再移除它们调用的函数，避免两套失效逻辑同时执行。
DROP TRIGGER activity_cache ON activities;
DROP TRIGGER class_cache ON activity_classes;
DROP TRIGGER dictionary_cache ON workspace_dictionary;
DROP FUNCTION workspace_invalidate();

-- 每个组织的每类数据各有一条版本记录。它只决定读取哪个缓存键，不负责检测表单并发冲突。
CREATE TABLE workspace_org_revisions (
    organization_id varchar(32) NOT NULL,
    kind text NOT NULL,
    revision uuid NOT NULL DEFAULT gen_random_uuid(),
    PRIMARY KEY(organization_id,kind)
);

-- 组织有值时才写入。首次写入用默认 UUID，此后命中联合主键时重新生成 UUID。
CREATE FUNCTION bump_workspace_revision(org varchar, category text) RETURNS void LANGUAGE sql AS $$
    INSERT INTO workspace_org_revisions(organization_id,kind)
    SELECT org,category WHERE org IS NOT NULL
    ON CONFLICT(organization_id,kind) DO UPDATE SET revision=gen_random_uuid();
$$;

-- 字典和活动班级关联表都有 organization_id，可以共享这个行级触发函数。
CREATE FUNCTION invalidate_workspace_org() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    previous_org varchar(32);
    next_org varchar(32);
BEGIN

    -- 插入只有新行，删除只有旧行，修改同时有两行。分开读取以确定受影响的组织。
    IF TG_OP <> 'INSERT' THEN previous_org := OLD.organization_id; END IF;
    IF TG_OP <> 'DELETE' THEN next_org := NEW.organization_id; END IF;

    -- 先更新原组织版本。若新组织与旧组织不同，再更新新组织。IS DISTINCT FROM 也能正确比较空值。
    PERFORM bump_workspace_revision(previous_org, TG_ARGV[0]);
    IF next_org IS DISTINCT FROM previous_org THEN
        PERFORM bump_workspace_revision(next_org, TG_ARGV[0]);
    END IF;
    RETURN NULL;
END $$;

-- 活动主表没有 organization_id，需要通过 activity_classes 根据活动 ID 找到所属组织。
CREATE FUNCTION invalidate_workspace_activity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM bump_workspace_revision(organization_id,'activities')
    FROM activity_classes WHERE activity_id=COALESCE(NEW.id, OLD.id);
    RETURN NULL;
END $$;

-- 只监听会影响活动摘要的字段及增删操作。触发器仍属于原事务，回滚时缓存版本也会恢复。
CREATE TRIGGER activity_cache AFTER INSERT OR UPDATE OF title,status,created_at OR DELETE ON activities
FOR EACH ROW EXECUTE FUNCTION invalidate_workspace_activity();

-- 关联表变化可能让活动移入或移出某组织或班级，因此也需要切换活动缓存键。
CREATE TRIGGER class_cache AFTER INSERT OR UPDATE OR DELETE ON activity_classes
FOR EACH ROW EXECUTE FUNCTION invalidate_workspace_org('activities');

-- 字典增删改触发组织字典版本变化。活动列表键同时使用活动与字典版本，因此会跟着更新。
CREATE TRIGGER dictionary_cache AFTER INSERT OR UPDATE OR DELETE ON workspace_dictionary
FOR EACH ROW EXECUTE FUNCTION invalidate_workspace_org('dictionary');

-- 过期会话按到期时间筛选和排序。该索引为 SessionCleanup 的分批清理提供查询路径。
CREATE INDEX IF NOT EXISTS auth_sessions_expiry_idx ON auth_sessions(expires_at);
```

## V36 授权版本与设备同步

[打开原始迁移文件](../src/main/resources/db/migration/V36__live_workspace_permissions.sql)

`organization_members.workspace_version` 记录该成员在本组织的授权版本。它与 V27 用于字典和活动缓存的组织版本分别维护。即使角色名和所选操作没变，只要修改了指定班级，受影响成员的版本也会更新。

1. [WorkspaceService](../src/main/java/com/activityassistant/service/WorkspaceService.java) 在修改授权的事务中递增版本。删除角色前先通过 `workspace_grants` 查找受影响的成员，避免级联删除后丢失关联。
2. 触发器通过 `pg_notify('workspace_changed', NEW.account_id)` 通知监听该数据库的服务节点。事务提交后才会投递，回滚时版本更新和通知都会取消。
3. 各节点向该账号的在线设备发送 `workspace` 事件。设备重新请求 `/auth/workspace`，按组织核对授权版本和菜单，重新加载受影响的班级。撤销最后一个有效角色后，该组织从参与者的 `scopes` 中消失。
4. 授权变更保留 `auth_sessions`。服务端每次操作都根据当前登录账号查询有效权限和班级范围，客户端收到通知的时间不会影响后端授权结果。
