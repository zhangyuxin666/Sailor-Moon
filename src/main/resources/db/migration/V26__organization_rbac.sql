-- One catalog of directory (M), page (C) and action (F) nodes.
CREATE TABLE workspace_menu (
    id varchar(32) PRIMARY KEY,
    parent_id varchar(32) REFERENCES workspace_menu(id),
    kind char(1) NOT NULL CHECK (kind IN ('M','C','F')),
    label varchar(50) NOT NULL,
    permission varchar(80) UNIQUE,
    sort_order integer NOT NULL,
    delegable boolean NOT NULL
);
INSERT INTO workspace_menu VALUES
    ('system', NULL, 'M','权限管理',NULL,10,false),
    ('roles','system','C','角色管理','system:role:list',11,false),
    ('role_add','roles','F','新增角色','system:role:add',12,false),
    ('role_edit','roles','F','修改角色','system:role:edit',13,false),
    ('role_remove','roles','F','删除角色','system:role:remove',14,false),
    ('members','system','C','成员授权','system:role:auth',15,false),
    ('school', NULL,'M','班级事务',NULL,20,true),
    ('activities','school','C','组织活动','school:activity:list',21,true),
    ('classes','school','C','班级概览','school:class:list',22,true),
    ('settings',NULL,'M','工作台设置',NULL,30,true),
    ('dictionary','settings','C','活动状态字典','system:dict:list',31,true),
    ('dict_add','dictionary','F','新增','system:dict:add',32,true),
    ('dict_edit','dictionary','F','编辑与停用','system:dict:edit',33,true),
    ('dict_remove','dictionary','F','删除','system:dict:remove',34,true);

ALTER TABLE workspace_roles
    ADD COLUMN role_key varchar(48),
    ADD COLUMN enabled boolean NOT NULL DEFAULT true,
    ADD COLUMN sort_order integer NOT NULL DEFAULT 0,
    ADD COLUMN data_scope varchar(12) NOT NULL DEFAULT 'ALL' CHECK (data_scope IN ('ALL','MEMBER','CUSTOM'));
UPDATE workspace_roles SET role_key='role_' || id;
ALTER TABLE workspace_roles ALTER COLUMN role_key SET NOT NULL,
    ADD UNIQUE(organization_id,role_key);
ALTER TABLE workspace_grants DROP CONSTRAINT workspace_grants_pkey,
    ADD PRIMARY KEY (organization_id,account_id,role_id);
CREATE INDEX workspace_grants_by_role ON workspace_grants(organization_id,role_id);
CREATE TABLE workspace_role_menu (
    organization_id varchar(32),
    role_id varchar(32),
    menu_id varchar(32) REFERENCES workspace_menu(id),
    PRIMARY KEY(organization_id,role_id,menu_id),
    FOREIGN KEY(organization_id,role_id) REFERENCES workspace_roles ON DELETE CASCADE
);
ALTER TABLE class_organizations ADD UNIQUE(organization_id,class_id);
CREATE TABLE workspace_role_class (
    organization_id varchar(32),
    role_id varchar(32),
    class_id varchar(32),
    PRIMARY KEY(organization_id,role_id,class_id),
    FOREIGN KEY(organization_id,role_id) REFERENCES workspace_roles ON DELETE CASCADE,
    FOREIGN KEY(organization_id,class_id) REFERENCES class_organizations(organization_id,class_id) ON DELETE CASCADE
);

-- Migrate only exact legacy permission names. Old activity readers retain organization-wide access.
INSERT INTO workspace_role_menu
SELECT DISTINCT r.organization_id,r.id,m.id
FROM workspace_roles r CROSS JOIN workspace_menu m
WHERE (m.id='activities' AND 'activity.read'=ANY(string_to_array(r.permissions,',')))
   OR (m.id='dictionary' AND 'dictionary.read'=ANY(string_to_array(r.permissions,',')))
   OR (m.id IN ('dictionary','dict_add','dict_edit','dict_remove')
       AND 'dictionary.write'=ANY(string_to_array(r.permissions,',')));
ALTER TABLE workspace_roles DROP COLUMN permissions;
ALTER TABLE workspace_roles ALTER COLUMN data_scope SET DEFAULT 'MEMBER';

-- Keep permission and scope paired, even when one user holds multiple roles.
CREATE VIEW workspace_access AS
SELECT m.organization_id,m.account_id,'admin'::varchar AS role_key,'组织管理员'::varchar AS role_name,
       NULL::varchar AS role_id,'ALL'::varchar AS data_scope,p.permission
FROM organization_members m JOIN accounts a ON a.id=m.account_id CROSS JOIN workspace_menu p
WHERE m.role IN ('owner','manager') AND a.role='manager' AND a.status='active' AND p.permission IS NOT NULL
UNION ALL
SELECT g.organization_id,g.account_id,r.role_key,r.name,r.id,r.data_scope,p.permission
FROM workspace_grants g JOIN workspace_roles r ON r.organization_id=g.organization_id AND r.id=g.role_id
JOIN organization_members m ON m.organization_id=g.organization_id AND m.account_id=g.account_id
JOIN accounts a ON a.id=g.account_id
JOIN workspace_role_menu rm ON rm.organization_id=g.organization_id AND rm.role_id=g.role_id
JOIN workspace_menu p ON p.id=rm.menu_id
WHERE r.enabled AND p.delegable AND p.permission IS NOT NULL AND m.role='participant'
  AND a.status='active' AND a.role='participant';
