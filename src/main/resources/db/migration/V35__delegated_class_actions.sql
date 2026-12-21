-- 仅增加可选操作，不修改现有角色或成员授权。新操作单独拥有页面，不隐含其他读写权限。
UPDATE workspace_menu SET label='查看班级活动', sort_order=41 WHERE id='activities';
UPDATE workspace_menu SET label='查看班级人数', sort_order=21 WHERE id='classes';
UPDATE workspace_menu SET label='活动状态（全组织）',sort_order=70 WHERE id='settings';
UPDATE workspace_menu SET label='查看活动状态',sort_order=71 WHERE id='dictionary';
UPDATE workspace_menu SET sort_order=sort_order+40 WHERE id IN ('dict_add','dict_edit','dict_remove');
INSERT INTO workspace_menu(id,parent_id,kind,label,permission,sort_order,delegable) VALUES
    ('events',NULL,'M','活动与签到',NULL,40,true),
    ('assignments',NULL,'M','作业',NULL,50,true),
    ('roster','school','C','管理班级成员','school:member:manage',22,true),
    ('notice','school','C','发布班级通知','school:notice:publish',23,true),
    ('statistics','school','C','查看班级统计','school:analytics:view',24,true),
    ('publish_activity','events','C','发布活动','school:activity:publish',42,true),
    ('edit_activity','events','C','编辑活动','school:activity:edit',43,true),
    ('attendance','events','C','协助签到','school:attendance:manage',44,true),
    ('feedback','events','C','查看活动反馈','school:feedback:view',45,true),
    ('publish_assignment','assignments','C','布置作业','school:assignment:publish',51,true),
    ('review_assignment','assignments','C','检查作业','school:assignment:review',52,true);
UPDATE workspace_menu SET parent_id='events' WHERE id='activities';

-- 保留历史反馈的可见范围。用户明确同意后才可向被授权者展示原文。
ALTER TABLE activity_feedback ADD COLUMN share_with_delegates boolean NOT NULL DEFAULT false;

-- 记录设置作业提醒的人，历史记录仍按原逻辑读取。
ALTER TABLE todo_reminders ADD COLUMN sender_id varchar(32);
