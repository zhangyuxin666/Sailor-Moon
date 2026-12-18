# 数据库与迁移脚本说明

项目数据库为 PostgreSQL 16 + pgvector，连接和 Flyway 配置见 [application.yml](../src/main/resources/application.yml)。服务端通过 MyBatis Mapper 访问数据库，模型不能直接写业务数据。

## 1. 结构初始化与版本管理

Spring 启动时由 Flyway 管理迁移，历史记录在 `flyway_schema_history`。首次需能创建 `vector` 扩展，仓库使用的 pgvector 镜像已提供该扩展。数据库账号权限和目标数据库须事先就绪。

## 2. V19 建库基线

- **新库**由 Flyway 一次执行 [B19__business_schema.sql](../src/main/resources/db/migration/B19__business_schema.sql)，建立截至 V19 的表、索引、约束、触发器和向量扩展。
- **已有 Flyway 历史的库**由 [DatabaseMigrationConfig.java](../src/main/java/com/activityassistant/config/DatabaseMigrationConfig.java) 从基线恢复原迁移资源，供 Flyway 保留原文件名、校验和及版本顺序。已完成的迁移继续保留历史记录，尚未执行的版本照常补齐。
- 现有非空架构需要有效的 Flyway 历史。升级前备份数据，保留原始错误和迁移记录。本地从旧源码更新后先执行 `mvn clean`，清除旧的编译资源副本。
- 下一次结构变更用 `V20__描述.sql`。保留已发布的基线和其中的历史 SQL 内容，使旧库继续通过校验。

## 3. 核心实体关系

- **组织与身份**：`accounts` 经 `organization_members` 归属组织，经 `class_members` 进入班级；`class_organizations` 将班级与组织关联。`auth_sessions` 与 `account_security` 保存会话和账号安全状态。
- **作业**：`todos`、`todo_assignees`、`todo_reminders`、`classroom_deliveries` 保存待办、成员提交和投递；`file_assets` 保存附件元数据，文件本体在上传目录/卷。
- **活动**：`activities` 与 `activity_classes`、`activity_workflows`、`activity_channels` 关联班级、流程和群渠道；`tasks` / `activity_task_assignees` / `task_dependencies` 保存任务身份与依赖。
- **报名与提醒**：`forms → registrations` 保存动态题目和完整历史回答，`reminders` 保存活动提醒；取消凭证只存哈希。`activity_changes` 保存带版本管理的业务变更和通知状态。
- **编排与投递**：`agent_drafts`、`agent_runs`、`background_jobs`、`steps`、`idempotency_keys` 分别表示草案、业务运行、执行队列和已提交步骤；`outbound_deliveries`、`delivery_events` 等保留外发证据。
- **知识与复盘**：`rag_documents.organization_id IS NULL` 表示公共知识；资料包含内容、向量、版本和来源。`activity_recaps` 保存一次生成的统计快照及结果，不能据正文改写业务事实。
- **参与与模板**：`activity_participants` 是活动/账号复合主键的快照，签到与反馈引用该快照；`business_templates` 按组织存蓝图，`template_applications` 按账号/请求标识记录已产生的草案。

这些是逻辑关系，不代表每条均有数据库外键。V1 中多处归属由业务服务验证，新增迁移的实际外键与 CHECK 以 SQL 为准，不能只靠字段名推断删除级联。

## 4. 约束、隔离与并发

活动变更先通过 `ActivityGate` 锁活动。有效报名身份使用部分唯一索引，报名请求键防止重放重复；任务按活动/plan_key 约束。依赖防环和当前成员资格等规则由服务层补充。

业务运行与队列状态不同：`agent_runs` 是 pending/running/waiting_input/succeeded/failed/cancelled，队列表关心 queued/running/succeeded/failed。租约期限和领取版本用于拒绝过期执行者提交，步骤唯一键支持已完成结果复用。

参与记录按活动/账号唯一，评分 CHECK 限 1–5，反馈版本防止静默覆盖；快照保留历史，当前成员权限需实时复查。模板应用、复盘生成和参与提交各有自己的请求重放约束，不应互换幂等作用域。

RAG SQL 过滤组织/公共资料及 embedding_profile；仅配置相同维度不代表向量空间兼容。时间字段存在历史 VARCHAR 和新增 TIMESTAMPTZ，客户端新写入使用明确时区；旧无偏移时间按系统 TIMEZONE 解释。

## 5. 迁移记录与备份恢复

可在正确数据库中查看迁移版本，例如：

```sql
SELECT installed_rank, version, description, success
FROM flyway_schema_history ORDER BY installed_rank;
```

备份和恢复须一起保存数据库、附件以及 QQ 网关持久日志；镜像和 SQL 结构不能代替这些数据。[backup.ps1](../scripts/backup.ps1) 与 [restore.ps1](../scripts/restore.ps1) 要求显式项目名并先停止除 PostgreSQL 外的所有服务；恢复只接受新隔离项目的空数据库和空附件/日志存储，不先运行 Flyway，也不覆盖已有数据。完整命令及校验边界见 [DEPLOYMENT.md](DEPLOYMENT.md)。恢复到独立环境后需实际核对数据、文件下载、组织权限和投递状态，本文件不表示恢复已经验收完成。

## 数据复制与读写分离

启用 `compose.replication.yml` 后，`postgres` 是唯一写入主库，`postgres-replica` 是 PostgreSQL 16 物理流复制从库，分别使用 `postgres_data` 和 `postgres_replica_data`。`activity_replicator` 仅承担复制；`activity_reader` 仅有 public 表的 SELECT 权限，后续主账号创建的表也自动授予 SELECT。Flyway 只连接主库。复制槽限制 WAL 保留为 1GB，过期从库需要以新空卷重建，不能覆盖主库卷。

应用仅对审查后的 `ReplicaReads.readMapper` 路径使用从库；以主库 WAL 位置检查从库同步进度，落后/失效则回主库。事务、权限、报名名额、复盘快照和一致性导出仍在主库完成。启动、权限验证、复制状态及备份恢复注意事项见 [READ_WRITE_SPLIT.md](READ_WRITE_SPLIT.md)。
