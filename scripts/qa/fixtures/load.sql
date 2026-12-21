-- 仅在新建的隔离库中使用，管理员由 /auth/bootstrap 创建。
INSERT INTO accounts(id,username,display_name,password_hash,role,status,created_at)
SELECT 'mgr'||n,'load_mgr'||n,'Manager '||n,password_hash,'manager','active',created_at
FROM accounts CROSS JOIN generate_series(1,7) n WHERE username='load_mgr0';
INSERT INTO organization_members(organization_id,account_id,role,created_at)
SELECT id,'mgr'||n,'manager',created_at FROM organizations CROSS JOIN generate_series(1,7) n;
INSERT INTO account_security(account_id,password_changed_at)
SELECT id,created_at FROM accounts WHERE id LIKE 'mgr%';
INSERT INTO messages(recipient,recipient_account_id,content,created_at)
SELECT username,id,username||':'||n,created_at FROM accounts CROSS JOIN generate_series(1,120) n;
INSERT INTO accounts(id,username,display_name,password_hash,role,status,created_at)
SELECT 'student'||n,'student'||n,'Student '||n,password_hash,'participant','active',created_at
FROM accounts CROSS JOIN generate_series(1,200) n WHERE username='load_mgr0';
INSERT INTO classes(id,name,manager_id,created_at)
SELECT 'class'||n,'Class '||n,id,(date '2026-01-01'+n)::text FROM accounts CROSS JOIN generate_series(1,8) n
WHERE username='load_mgr0';
INSERT INTO class_organizations(class_id,organization_id)
SELECT c.id,o.id FROM classes c CROSS JOIN organizations o;
INSERT INTO class_members(class_id,account_id,created_at)
SELECT 'class'||((n-1)/25+1),'student'||n,'2026-01-01' FROM generate_series(1,200) n;
INSERT INTO todos(id,class_id,creator_id,title,deadline,created_at)
SELECT id||'todo'||n,id,manager_id,'Homework '||n,'2030-01-01T08:00:00Z',(date '2026-02-01'+n)::text
FROM classes CROSS JOIN generate_series(1,10) n;
INSERT INTO todo_assignees(todo_id,account_id,status,updated_at)
SELECT t.id,m.account_id,CASE WHEN substr(m.account_id,8)::int%5=0 THEN 'done' ELSE 'pending' END,t.created_at
FROM todos t JOIN class_members m ON m.class_id=t.class_id;
INSERT INTO activities(id,user_id,title,raw_input,plan_json,status,created_at)
SELECT id,'load_mgr0',id,'load','{}','ready','2026-01-01' FROM (VALUES ('large'),('race')) s(id);
INSERT INTO forms(id,activity_id,title,fields_json,created_at,capacity)
SELECT id,id,title,'[]',created_at,CASE WHEN id='race' THEN 32 ELSE 20000 END FROM activities;
INSERT INTO registrations(form_id,name,contact,extra_json,created_at,identity_key,request_id)
SELECT 'large','seed'||n,'seed'||n,'{}','2026-01-01',md5(n::text),'seed-row-'||n
FROM generate_series(1,10000) n;
VACUUM ANALYZE registrations;
ANALYZE;
CREATE EXTENSION pg_stat_statements;
