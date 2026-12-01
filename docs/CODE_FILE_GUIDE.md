# 活动管家代码文件职责速查表

按 **Ctrl+F 搜功能词或文件名**。老师问“接口在哪里”时先找 `Controller`，问“规则在哪里”时看 `Service`，问“SQL 或约束在哪里”时看 `Mapper` 和 Flyway 迁移。文件链接下的路径以仓库根目录为起点。

## 老师点名时先打开这些文件

- **登录与权限**　[AuthController.java](../src/main/java/com/activityassistant/controller/AuthController.java) 接收登录请求，[AuthService.java](../src/main/java/com/activityassistant/service/AuthService.java) 签发和校验会话，[SessionAuthenticationFilter.java](../src/main/java/com/activityassistant/security/SessionAuthenticationFilter.java) 从 Cookie 恢复身份，[AnalyticsService.java](../src/main/java/com/activityassistant/service/AnalyticsService.java) 演示角色之外还会查组织和班级归属。
- **并发报名**　[ActivityController.java](../src/main/java/com/activityassistant/controller/ActivityController.java) 对应 `POST /forms/{formId}/registrations`，[RegistrationService.java](../src/main/java/com/activityassistant/service/RegistrationService.java) 管锁、名额和重复请求，[RegistrationMapper.java](../src/main/java/com/activityassistant/mapper/RegistrationMapper.java) 执行表单锁、计数与插入 SQL。
- **大屏实时刷新**　[V19 基线中的 analytics_changed 触发器](../src/main/resources/db/migration/B19__business_schema.sql) 发出数据库变更通知，[AnalyticsNotifier.java](../src/main/java/com/activityassistant/service/AnalyticsNotifier.java) 接收，[RabbitEventConfig.java](../src/main/java/com/activityassistant/config/RabbitEventConfig.java) 配置分发，[AnalyticsStreamService.java](../src/main/java/com/activityassistant/service/AnalyticsStreamService.java) 推送快照，[Analytics.tsx](../web/src/features/dashboard/Analytics.tsx) 接收并显示。
- **Agent 草案和执行**　[AgentController.java](../src/main/java/com/activityassistant/controller/AgentController.java) 对应草案生成和发布接口，[AgentDraftService.java](../src/main/java/com/activityassistant/service/AgentDraftService.java) 保存人工确认的方案，[llm.py](../ai_service/llm.py) 负责 AI 生成与降级，[ActivityOrchestrator.java](../src/main/java/com/activityassistant/service/orchestration/ActivityOrchestrator.java) 按计划执行。
- **文件断点续传**　[FileController.java](../src/main/java/com/activityassistant/controller/FileController.java) 提供上传和下载接口，[FileService.java](../src/main/java/com/activityassistant/service/FileService.java) 处理上传会话、分片和合并，[StorageService.java](../src/main/java/com/activityassistant/service/StorageService.java) 处理磁盘文件。
- **Nginx 和 Docker**　[nginx.conf](../deploy/proxy/nginx.conf) 看轮询和故障转移，[compose.cluster.yml](../compose.cluster.yml) 看双实例，[Dockerfile.api](../deploy/docker/Dockerfile.api) 看前端构建、WAR 打包和 Tomcat 运行，[show-cluster.ps1](../scripts/show-cluster.ps1) 看演示脚本。
- **Kafka/Flink 兴趣推荐**　[BehaviorStreamBridge.java](../src/main/java/com/activityassistant/service/BehaviorStreamBridge.java) 负责行为事件和计算结果的进出，[activity-interest-app.sql](../scripts/flink/activity-interest-app.sql) 定义窗口计算，[ActivityBehaviorService.java](../src/main/java/com/activityassistant/service/ActivityBehaviorService.java) 使用兴趣数据生成推荐。

## 文件职责表

以下逐文件列出源码、测试、SQL、工程脚本和相关配置。前端图像和其他静态素材、说明文档、Git 编辑器配置等可在仓库的原目录查看。

| 模块 | 文件路径 | 负责什么 |
| --- | --- | --- |
| Java 启动 | [`src/main/java/com/activityassistant/ActivityAssistantApplication.java`](../src/main/java/com/activityassistant/ActivityAssistantApplication.java) | Spring Boot 启动类，兼容外部 Tomcat 的 WAR 部署 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ActivityBehaviorController.java`](../src/main/java/com/activityassistant/controller/ActivityBehaviorController.java) | 接收浏览、停留、分享等行为及查询个人兴趣概况 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ActivityController.java`](../src/main/java/com/activityassistant/controller/ActivityController.java) | 提供活动创建、详情、运行、公开表单、任务状态与日历等接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ActivityReactionController.java`](../src/main/java/com/activityassistant/controller/ActivityReactionController.java) | 提供点赞、收藏和个人收藏列表接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/AgentController.java`](../src/main/java/com/activityassistant/controller/AgentController.java) | 提供草案生成、创建、列表、编辑和发布接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/AnalyticsController.java`](../src/main/java/com/activityassistant/controller/AnalyticsController.java) | 提供大屏概览查询与 SSE 订阅接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ApiExceptionHandler.java`](../src/main/java/com/activityassistant/controller/ApiExceptionHandler.java) | 统一把业务异常和参数错误转换成 HTTP 错误响应 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/AuthController.java`](../src/main/java/com/activityassistant/controller/AuthController.java) | 处理密码登录、注册、初始化、改密、退出及账号相关 HTTP 接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ClassroomController.java`](../src/main/java/com/activityassistant/controller/ClassroomController.java) | 提供班级、成员、Excel 导入、作业和提交接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ClusterController.java`](../src/main/java/com/activityassistant/controller/ClusterController.java) | 返回当前应用节点身份，用于验证负载均衡 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/DatabaseRoutingController.java`](../src/main/java/com/activityassistant/controller/DatabaseRoutingController.java) | 提供仅管理者可查看的数据库分流状态 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/DeliveryRecoveryController.java`](../src/main/java/com/activityassistant/controller/DeliveryRecoveryController.java) | 提供投递结果核对与提醒重试入口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ExportController.java`](../src/main/java/com/activityassistant/controller/ExportController.java) | 提供业务 CSV 下载接口并设置响应头 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/FileController.java`](../src/main/java/com/activityassistant/controller/FileController.java) | 提供分片上传、进度、完成、取消、文件列表与下载等接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/InternalQqController.java`](../src/main/java/com/activityassistant/controller/InternalQqController.java) | 接收来自 QQ 网关的内部事件 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/KnowledgeController.java`](../src/main/java/com/activityassistant/controller/KnowledgeController.java) | 提供知识资料维护和重索引接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/LoginMethodsController.java`](../src/main/java/com/activityassistant/controller/LoginMethodsController.java) | 提供微信扫码、手机号验证码及绑定和解绑接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ManagementController.java`](../src/main/java/com/activityassistant/controller/ManagementController.java) | 提供报名设置、取消、改期、任务管理、变更记录和站内通知接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/NotificationStreamController.java`](../src/main/java/com/activityassistant/controller/NotificationStreamController.java) | 提供个人站内消息 SSE 订阅接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/PageController.java`](../src/main/java/com/activityassistant/controller/PageController.java) | 转发 React 页面路由，提供健康和就绪检查 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/ParticipationController.java`](../src/main/java/com/activityassistant/controller/ParticipationController.java) | 提供签到、反馈、开放设置及参与统计接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/RecapController.java`](../src/main/java/com/activityassistant/controller/RecapController.java) | 提供生成、查看复盘和结束活动接口 |
| Java 接口 | [`src/main/java/com/activityassistant/controller/TemplateController.java`](../src/main/java/com/activityassistant/controller/TemplateController.java) | 提供业务模板的维护及应用接口 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AccountAdministrationService.java`](../src/main/java/com/activityassistant/service/AccountAdministrationService.java) | 处理账号管理，包括受组织权限约束的密码重置 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ActivityBehaviorService.java`](../src/main/java/com/activityassistant/service/ActivityBehaviorService.java) | 校验和记录行为事件、生成兴趣概况及定时推荐 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ActivityGate.java`](../src/main/java/com/activityassistant/service/ActivityGate.java) | 统一活动事务加锁、归属检查、变更版本和请求重放 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ActivityManagementService.java`](../src/main/java/com/activityassistant/service/ActivityManagementService.java) | 处理改期、取消和活动变更相关规则 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ActivityReactionService.java`](../src/main/java/com/activityassistant/service/ActivityReactionService.java) | 处理点赞、收藏和个人收藏查询 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ActivityReference.java`](../src/main/java/com/activityassistant/service/ActivityReference.java) | 读取生成活动草案时上传的 PDF、DOCX、TXT 或 Markdown 参考文档并提取文字 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ActivityService.java`](../src/main/java/com/activityassistant/service/ActivityService.java) | 串联活动创建、可见列表、公开表单、任务和运行等业务 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AgentDraftService.java`](../src/main/java/com/activityassistant/service/AgentDraftService.java) | 分析并保存可编辑草案，校验并发布人工确认的执行计划 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AgentRunService.java`](../src/main/java/com/activityassistant/service/AgentRunService.java) | 维护 Agent 运行记录、进度视图和状态写入 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AnalyticsEventConsumer.java`](../src/main/java/com/activityassistant/service/AnalyticsEventConsumer.java) | 消费大屏刷新事件，触发当前实例 SSE 广播 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AnalyticsEventPublisher.java`](../src/main/java/com/activityassistant/service/AnalyticsEventPublisher.java) | 发布大屏事件，RabbitMQ 不可用时触发本机刷新 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AnalyticsNotifier.java`](../src/main/java/com/activityassistant/service/AnalyticsNotifier.java) | 监听 PostgreSQL 大屏变更和站内消息通知，分派给相应服务 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AnalyticsService.java`](../src/main/java/com/activityassistant/service/AnalyticsService.java) | 检查管理者组织范围并计算大屏指标 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AnalyticsStreamService.java`](../src/main/java/com/activityassistant/service/AnalyticsStreamService.java) | 管理大屏 SSE 订阅、初始快照、合并刷新和心跳 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AuditService.java`](../src/main/java/com/activityassistant/service/AuditService.java) | 把操作者、组织、动作、资源和详情写入业务审计 |
| Java 业务 | [`src/main/java/com/activityassistant/service/AuthService.java`](../src/main/java/com/activityassistant/service/AuthService.java) | 处理登录注册、会话签发校验和改密等账号认证逻辑 |
| Java 业务 | [`src/main/java/com/activityassistant/service/BackgroundJobService.java`](../src/main/java/com/activityassistant/service/BackgroundJobService.java) | 管理数据库后台任务入队、领取、推进、失败与恢复 |
| Java 业务 | [`src/main/java/com/activityassistant/service/BehaviorStreamBridge.java`](../src/main/java/com/activityassistant/service/BehaviorStreamBridge.java) | 向 Kafka 发布待发送行为事件并消费 Flink 窗口结果入库 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ChangeDeliveryService.java`](../src/main/java/com/activityassistant/service/ChangeDeliveryService.java) | 处理活动变更的后台通知投递、结果记录及重试 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ClassroomService.java`](../src/main/java/com/activityassistant/service/ClassroomService.java) | 处理班级、名册、成员、待办作业、提交和权限 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ConfirmedPlans.java`](../src/main/java/com/activityassistant/service/ConfirmedPlans.java) | 整理并校验已确认计划、工作流、题目和执行输入 |
| Java 业务 | [`src/main/java/com/activityassistant/service/DatabaseHealthService.java`](../src/main/java/com/activityassistant/service/DatabaseHealthService.java) | 查询数据库可用性，为应用就绪检查提供结果 |
| Java 业务 | [`src/main/java/com/activityassistant/service/DeliveryLogService.java`](../src/main/java/com/activityassistant/service/DeliveryLogService.java) | 记录与读取外部消息投递结果 |
| Java 业务 | [`src/main/java/com/activityassistant/service/DeliveryRecoveryService.java`](../src/main/java/com/activityassistant/service/DeliveryRecoveryService.java) | 核对未知投递结果并发起符合条件的提醒重试 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ExportService.java`](../src/main/java/com/activityassistant/service/ExportService.java) | 按授权范围提取报名、作业或参与数据并生成 CSV |
| Java 业务 | [`src/main/java/com/activityassistant/service/FileService.java`](../src/main/java/com/activityassistant/service/FileService.java) | 处理分片上传会话、分片校验、合并结果和文件访问规则 |
| Java 业务 | [`src/main/java/com/activityassistant/service/JobLease.java`](../src/main/java/com/activityassistant/service/JobLease.java) | 保存并检查后台任务的领取令牌、租约版本和执行期限 |
| Java 业务 | [`src/main/java/com/activityassistant/service/JobScheduler.java`](../src/main/java/com/activityassistant/service/JobScheduler.java) | 调度后台任务和提醒，负责工作线程、续约及回收 |
| Java 业务 | [`src/main/java/com/activityassistant/service/KnowledgeService.java`](../src/main/java/com/activityassistant/service/KnowledgeService.java) | 维护组织资料、调用向量生成并保存文档及分片 |
| Java 业务 | [`src/main/java/com/activityassistant/service/LoginMethods.java`](../src/main/java/com/activityassistant/service/LoginMethods.java) | 处理短信或微信登录与绑定、验证码及 OAuth 状态等业务规则 |
| Java 业务 | [`src/main/java/com/activityassistant/service/LoginProviders.java`](../src/main/java/com/activityassistant/service/LoginProviders.java) | 封装微信和短信服务商调用 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ManagementQueries.java`](../src/main/java/com/activityassistant/service/ManagementQueries.java) | 查询权限范围内的变更记录、通知及管理信息 |
| Java 业务 | [`src/main/java/com/activityassistant/service/NotificationStreamService.java`](../src/main/java/com/activityassistant/service/NotificationStreamService.java) | 管理按账号订阅的站内消息 SSE 并向指定账号推送 |
| Java 业务 | [`src/main/java/com/activityassistant/service/orchestration/ActivityOrchestrator.java`](../src/main/java/com/activityassistant/service/orchestration/ActivityOrchestrator.java) | 按人工确认计划执行受限业务步骤，驱动任务、表单、通知和提醒 |
| Java 业务 | [`src/main/java/com/activityassistant/service/orchestration/AgentContext.java`](../src/main/java/com/activityassistant/service/orchestration/AgentContext.java) | 封装 Agent 编排执行所需的活动与运行上下文 |
| Java 业务 | [`src/main/java/com/activityassistant/service/orchestration/AgentResult.java`](../src/main/java/com/activityassistant/service/orchestration/AgentResult.java) | 定义编排结束返回的执行结果 |
| Java 业务 | [`src/main/java/com/activityassistant/service/orchestration/ExecutionJournal.java`](../src/main/java/com/activityassistant/service/orchestration/ExecutionJournal.java) | 记录步骤开始、完成、失败及之前结果的复用 |
| Java 业务 | [`src/main/java/com/activityassistant/service/orchestration/RunStatus.java`](../src/main/java/com/activityassistant/service/orchestration/RunStatus.java) | 定义运行状态及状态协议 |
| Java 业务 | [`src/main/java/com/activityassistant/service/OutboundDeliveryService.java`](../src/main/java/com/activityassistant/service/OutboundDeliveryService.java) | 用幂等键执行外部投递并处理不确定结果 |
| Java 业务 | [`src/main/java/com/activityassistant/service/OutboundStore.java`](../src/main/java/com/activityassistant/service/OutboundStore.java) | 保存和推进外部投递状态、凭据与幂等记录 |
| Java 业务 | [`src/main/java/com/activityassistant/service/ParticipationService.java`](../src/main/java/com/activityassistant/service/ParticipationService.java) | 管理开放设置、参与者快照、签到、反馈和到场统计 |
| Java 业务 | [`src/main/java/com/activityassistant/service/QqService.java`](../src/main/java/com/activityassistant/service/QqService.java) | 处理 QQ 群授权、群消息事件及活动通知业务 |
| Java 业务 | [`src/main/java/com/activityassistant/service/RecapService.java`](../src/main/java/com/activityassistant/service/RecapService.java) | 核验权限、调用 AI 生成复盘，并管理生成结果 |
| Java 业务 | [`src/main/java/com/activityassistant/service/RecapStore.java`](../src/main/java/com/activityassistant/service/RecapStore.java) | 保存可信统计快照、复盘版本及状态 |
| Java 业务 | [`src/main/java/com/activityassistant/service/RegistrationService.java`](../src/main/java/com/activityassistant/service/RegistrationService.java) | 处理报名容量、截止、并发锁、重复提交、回执与取消 |
| Java 业务 | [`src/main/java/com/activityassistant/service/RunLifecycleService.java`](../src/main/java/com/activityassistant/service/RunLifecycleService.java) | 管理运行补充信息、恢复、取消和状态转换 |
| Java 业务 | [`src/main/java/com/activityassistant/service/StorageService.java`](../src/main/java/com/activityassistant/service/StorageService.java) | 管理文件在磁盘上的写入和读取、文件标识与访问 |
| Java 业务 | [`src/main/java/com/activityassistant/service/TaskManagementService.java`](../src/main/java/com/activityassistant/service/TaskManagementService.java) | 处理任务新建、依赖、状态、指派和改派 |
| Java 业务 | [`src/main/java/com/activityassistant/service/TemplateService.java`](../src/main/java/com/activityassistant/service/TemplateService.java) | 维护组织业务模板并将模板应用为草案 |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/AccountAdministrationMapper.java`](../src/main/java/com/activityassistant/mapper/AccountAdministrationMapper.java) | 账号管理、所属组织与账号变更 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ActivityGateMapper.java`](../src/main/java/com/activityassistant/mapper/ActivityGateMapper.java) | 锁定活动及写入变更、通知等共用 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ActivityManagementMapper.java`](../src/main/java/com/activityassistant/mapper/ActivityManagementMapper.java) | 改期、取消、活动及提醒变更 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ActivityMapper.java`](../src/main/java/com/activityassistant/mapper/ActivityMapper.java) | 活动、任务、提醒、表单等活动基础 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ActivityReactionMapper.java`](../src/main/java/com/activityassistant/mapper/ActivityReactionMapper.java) | 点赞、收藏和反应统计 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ActivityWorkflowMapper.java`](../src/main/java/com/activityassistant/mapper/ActivityWorkflowMapper.java) | 工作流创建所需的任务、表单等业务 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/AgentDraftMapper.java`](../src/main/java/com/activityassistant/mapper/AgentDraftMapper.java) | 草案创建、查询、锁定、保存和发布状态 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/AgentRunMapper.java`](../src/main/java/com/activityassistant/mapper/AgentRunMapper.java) | 运行记录及执行状态的 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/AnalyticsMapper.java`](../src/main/java/com/activityassistant/mapper/AnalyticsMapper.java) | 大屏统计、趋势、参与度和组织班级范围 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/AuditMapper.java`](../src/main/java/com/activityassistant/mapper/AuditMapper.java) | 审计日志的写入和查询 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/AuthMapper.java`](../src/main/java/com/activityassistant/mapper/AuthMapper.java) | 账号、组织成员关系和会话认证 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/BackgroundJobMapper.java`](../src/main/java/com/activityassistant/mapper/BackgroundJobMapper.java) | 后台作业入队、领取、续约、完成与回收 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/BehaviorMapper.java`](../src/main/java/com/activityassistant/mapper/BehaviorMapper.java) | 记录行为事件、查询本地兴趣画像和保存推荐相关 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/BehaviorStreamMapper.java`](../src/main/java/com/activityassistant/mapper/BehaviorStreamMapper.java) | 查询待发布行为事件并写入 Flink 兴趣窗口 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ChangeDeliveryMapper.java`](../src/main/java/com/activityassistant/mapper/ChangeDeliveryMapper.java) | 读取变更通知任务及更新投递结果 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ClassroomMapper.java`](../src/main/java/com/activityassistant/mapper/ClassroomMapper.java) | 班级、组织、成员与作业基础 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ClassroomSubmissionMapper.java`](../src/main/java/com/activityassistant/mapper/ClassroomSubmissionMapper.java) | 处理作业提交和附件关联 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/DatabaseHealthMapper.java`](../src/main/java/com/activityassistant/mapper/DatabaseHealthMapper.java) | 数据库可用性探测 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/DeliveryLogMapper.java`](../src/main/java/com/activityassistant/mapper/DeliveryLogMapper.java) | 外部投递日志查询和写入 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/DeliveryRecoveryMapper.java`](../src/main/java/com/activityassistant/mapper/DeliveryRecoveryMapper.java) | 待核对投递、提醒恢复和重试相关 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ExecutionJournalMapper.java`](../src/main/java/com/activityassistant/mapper/ExecutionJournalMapper.java) | 步骤执行日志、尝试次数和结果状态 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ExportMapper.java`](../src/main/java/com/activityassistant/mapper/ExportMapper.java) | 按业务范围提取 CSV 所需数据的 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/FileAssetMapper.java`](../src/main/java/com/activityassistant/mapper/FileAssetMapper.java) | 文件资产、分片、上传会话及完成状态 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/JobSchedulerMapper.java`](../src/main/java/com/activityassistant/mapper/JobSchedulerMapper.java) | 调度器发现待发送提醒等调度相关 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/KnowledgeMapper.java`](../src/main/java/com/activityassistant/mapper/KnowledgeMapper.java) | 文档与分片、向量版本、去重和索引数据 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/LoginMethodMapper.java`](../src/main/java/com/activityassistant/mapper/LoginMethodMapper.java) | 登录绑定、验证码、微信授权状态与会话相关 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ManagementMapper.java`](../src/main/java/com/activityassistant/mapper/ManagementMapper.java) | 活动管理查询、通知列表和变更记录相关 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/OutboundMapper.java`](../src/main/java/com/activityassistant/mapper/OutboundMapper.java) | 外部投递的幂等键、锁定与状态持久化 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ParticipationMapper.java`](../src/main/java/com/activityassistant/mapper/ParticipationMapper.java) | 参与者快照、签到、反馈、开放状态及统计 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/QqMapper.java`](../src/main/java/com/activityassistant/mapper/QqMapper.java) | QQ 群、绑定码及权限关联数据 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/RecapMapper.java`](../src/main/java/com/activityassistant/mapper/RecapMapper.java) | 复盘统计、快照、版本和生成记录 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/RegistrationMapper.java`](../src/main/java/com/activityassistant/mapper/RegistrationMapper.java) | 表单锁定、报名计数、保存、回执及取消 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/ReplicationMapper.java`](../src/main/java/com/activityassistant/mapper/ReplicationMapper.java) | 读取 PostgreSQL 主从复制及 WAL 状态 |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/RunLifecycleMapper.java`](../src/main/java/com/activityassistant/mapper/RunLifecycleMapper.java) | 运行补充输入、活动及运行锁和状态转换 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/TaskManagementMapper.java`](../src/main/java/com/activityassistant/mapper/TaskManagementMapper.java) | 任务详情、依赖、负责人和更新 SQL |
| MyBatis SQL | [`src/main/java/com/activityassistant/mapper/TemplateMapper.java`](../src/main/java/com/activityassistant/mapper/TemplateMapper.java) | 业务模板和应用记录 SQL |
| Java 请求模型 | [`src/main/java/com/activityassistant/dto/ApiModels.java`](../src/main/java/com/activityassistant/dto/ApiModels.java) | 定义 HTTP 请求 DTO 和校验规则 |
| Java 持久化模型 | [`src/main/java/com/activityassistant/entity/Activity.java`](../src/main/java/com/activityassistant/entity/Activity.java) | 定义活动的类型化持久化记录 |
| Java 持久化模型 | [`src/main/java/com/activityassistant/entity/AuditEntry.java`](../src/main/java/com/activityassistant/entity/AuditEntry.java) | 定义审计条目的类型化数据字段 |
| Java 持久化模型 | [`src/main/java/com/activityassistant/entity/ExecutionStepData.java`](../src/main/java/com/activityassistant/entity/ExecutionStepData.java) | 定义工作流步骤执行记录的数据结构 |
| Java 持久化模型 | [`src/main/java/com/activityassistant/entity/InterestWindow.java`](../src/main/java/com/activityassistant/entity/InterestWindow.java) | 定义行为兴趣统计窗口的数据结构 |
| Java 持久化模型 | [`src/main/java/com/activityassistant/entity/NewRegistration.java`](../src/main/java/com/activityassistant/entity/NewRegistration.java) | 封装插入报名记录时所需字段 |
| Java 持久化模型 | [`src/main/java/com/activityassistant/entity/SubmissionFile.java`](../src/main/java/com/activityassistant/entity/SubmissionFile.java) | 描述作业提交关联文件的数据 |
| Java 配置 | [`src/main/java/com/activityassistant/config/DatabaseMigrationConfig.java`](../src/main/java/com/activityassistant/config/DatabaseMigrationConfig.java) | 使用 Flyway 基线初始化空库，并让旧库按原始历史继续校验和升级 |
| Java 配置 | [`src/main/java/com/activityassistant/config/AppProperties.java`](../src/main/java/com/activityassistant/config/AppProperties.java) | 集中读取应用参数，包括会话、存储、AI 和 QQ 配置 |
| Java 配置 | [`src/main/java/com/activityassistant/config/HttpClientConfig.java`](../src/main/java/com/activityassistant/config/HttpClientConfig.java) | 注册供服务间调用使用的 HTTP 客户端 |
| Java 配置 | [`src/main/java/com/activityassistant/config/LoginMethodProperties.java`](../src/main/java/com/activityassistant/config/LoginMethodProperties.java) | 读取微信扫码和短信登录相关配置 |
| Java 配置 | [`src/main/java/com/activityassistant/config/RabbitEventConfig.java`](../src/main/java/com/activityassistant/config/RabbitEventConfig.java) | 声明 RabbitMQ 主题交换机、每实例临时队列和大屏路由绑定 |
| Java 配置 | [`src/main/java/com/activityassistant/config/SecurityConfig.java`](../src/main/java/com/activityassistant/config/SecurityConfig.java) | 配置 Spring Security 路由准入、认证失败响应、安全头和过滤器 |
| Java 配置 | [`src/main/java/com/activityassistant/config/WebConfig.java`](../src/main/java/com/activityassistant/config/WebConfig.java) | 配置 `/static/**` 路径对应的 classpath 静态资源 |
| 认证安全 | [`src/main/java/com/activityassistant/security/AccountPrincipal.java`](../src/main/java/com/activityassistant/security/AccountPrincipal.java) | 定义已认证账号身份和角色判断 |
| 认证安全 | [`src/main/java/com/activityassistant/security/OriginValidationFilter.java`](../src/main/java/com/activityassistant/security/OriginValidationFilter.java) | 检查带会话且含 Origin 的写请求来源 |
| 认证安全 | [`src/main/java/com/activityassistant/security/PasswordHasher.java`](../src/main/java/com/activityassistant/security/PasswordHasher.java) | 用 PBKDF2 对密码加盐派生并校验 |
| 认证安全 | [`src/main/java/com/activityassistant/security/SessionAuthenticationFilter.java`](../src/main/java/com/activityassistant/security/SessionAuthenticationFilter.java) | 从 Cookie 查会话、建立 Spring Security 身份并限制未改初始密码账号 |
| 服务调用 | [`src/main/java/com/activityassistant/integration/AiClient.java`](../src/main/java/com/activityassistant/integration/AiClient.java) | 封装 Java 对 FastAPI 内部接口的调用 |
| 服务调用 | [`src/main/java/com/activityassistant/integration/QqGatewayClient.java`](../src/main/java/com/activityassistant/integration/QqGatewayClient.java) | 封装 Java 对 QQ 网关发送及投递查询接口的调用 |
| 数据源 | [`src/main/java/com/activityassistant/persistence/ReplicaReads.java`](../src/main/java/com/activityassistant/persistence/ReplicaReads.java) | 管理只读连接池、WAL 同步屏障、从库回退和分流计数 |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/ApiException.java`](../src/main/java/com/activityassistant/support/ApiException.java) | 携带业务错误信息和 HTTP 状态的异常 |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/ChunkChecksumException.java`](../src/main/java/com/activityassistant/support/ChunkChecksumException.java) | 标识上传分片校验和不一致 |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/CsvExport.java`](../src/main/java/com/activityassistant/support/CsvExport.java) | 生成 CSV，处理字段转义及公式注入防护 |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/Ids.java`](../src/main/java/com/activityassistant/support/Ids.java) | 生成业务记录使用的短标识等 ID |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/MissingChunksException.java`](../src/main/java/com/activityassistant/support/MissingChunksException.java) | 标识合并上传时仍缺少的分片 |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/PublicErrors.java`](../src/main/java/com/activityassistant/support/PublicErrors.java) | 将内部失败转换为可向用户返回的错误 |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/RetryExecutor.java`](../src/main/java/com/activityassistant/support/RetryExecutor.java) | 封装有限重试执行 |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/Sha256.java`](../src/main/java/com/activityassistant/support/Sha256.java) | 计算文件或数据的 SHA-256 摘要 |
| Java 公共工具 | [`src/main/java/com/activityassistant/support/Times.java`](../src/main/java/com/activityassistant/support/Times.java) | 处理时间解析、格式化和时区等公共操作 |
| 数据库迁移 | [src/main/resources/db/migration/B19__business_schema.sql](../src/main/resources/db/migration/B19__business_schema.sql) | 初始化 V19 数据库，保留逐版 SQL 供旧库校验与补迁移 |
| 后端资源 | [`src/main/resources/application.yml`](../src/main/resources/application.yml) | 配置 Spring Boot 数据源、Flyway、服务地址、会话、上传与运行环境 |
| 后端资源 | [`src/main/resources/templates/class_roster_template.xlsx`](../src/main/resources/templates/class_roster_template.xlsx) | 提供班级成员导入所用的 Excel 模板 |
| 前端入口 | [`web/src/App.tsx`](../web/src/App.tsx) | 配置 React 路由及页面级入口 |
| 前端入口 | [`web/src/main.tsx`](../web/src/main.tsx) | 挂载 React 根节点并载入应用样式 |
| 前端入口 | [`web/src/vite-env.d.ts`](../web/src/vite-env.d.ts) | 声明 Vite 前端构建环境类型 |
| 前端业务 | [`web/src/features/account/Login.tsx`](../web/src/features/account/Login.tsx) | 展示登录和注册流程、登录方式切换 |
| 前端业务 | [`web/src/features/account/LoginMethodSettings.tsx`](../web/src/features/account/LoginMethodSettings.tsx) | 显示和管理微信与手机绑定 |
| 前端业务 | [`web/src/features/account/PhoneCodeForm.tsx`](../web/src/features/account/PhoneCodeForm.tsx) | 复用手机号和验证码输入、发送交互 |
| 前端业务 | [`web/src/features/account/Privacy.tsx`](../web/src/features/account/Privacy.tsx) | 呈现隐私信息和相关页面操作 |
| 前端业务 | [`web/src/features/account/Settings.tsx`](../web/src/features/account/Settings.tsx) | 提供账号设置、改密和其他账号管理入口 |
| 前端业务 | [`web/src/features/account/StardewLoginScene.tsx`](../web/src/features/account/StardewLoginScene.tsx) | 渲染登录页主题场景 |
| 前端业务 | [`web/src/features/activity/ActivityDetail.tsx`](../web/src/features/activity/ActivityDetail.tsx) | 组合活动详情、进度、任务、报名管理及复盘等界面 |
| 前端业务 | [`web/src/features/activity/ActivityEditor.tsx`](../web/src/features/activity/ActivityEditor.tsx) | 编辑活动字段、问题及生成的活动草案 |
| 前端业务 | [`web/src/features/activity/ActivityList.tsx`](../web/src/features/activity/ActivityList.tsx) | 展示当前用户可见的活动列表与筛选 |
| 前端业务 | [`web/src/features/activity/ActivityManagement.tsx`](../web/src/features/activity/ActivityManagement.tsx) | 提供改期、取消、报名规则、任务与变更记录的管理操作 |
| 前端业务 | [`web/src/features/activity/ActivityProgress.tsx`](../web/src/features/activity/ActivityProgress.tsx) | 渲染活动进度条及已完成和总步骤数量 |
| 前端业务 | [`web/src/features/activity/ActivityReactions.tsx`](../web/src/features/activity/ActivityReactions.tsx) | 呈现活动点赞、收藏等交互 |
| 前端业务 | [`web/src/features/activity/Agent.tsx`](../web/src/features/activity/Agent.tsx) | 管理自然语言需求、草案列表、编辑与发布页面 |
| 前端业务 | [`web/src/features/activity/GenerationInfo.tsx`](../web/src/features/activity/GenerationInfo.tsx) | 显示生成来源、依据和需用户确认的信息 |
| 前端业务 | [`web/src/features/activity/Participation.tsx`](../web/src/features/activity/Participation.tsx) | 提供参与者签到和反馈页面 |
| 前端业务 | [`web/src/features/activity/ParticipationManagement.tsx`](../web/src/features/activity/ParticipationManagement.tsx) | 提供管理者的签到反馈开关及统计面板 |
| 前端业务 | [`web/src/features/activity/PublicForm.tsx`](../web/src/features/activity/PublicForm.tsx) | 呈现公开报名表、提交、回执与取消交互 |
| 前端业务 | [`web/src/features/activity/RecapPanel.tsx`](../web/src/features/activity/RecapPanel.tsx) | 提供复盘生成、历史版本和结果展示 |
| 前端业务 | [`web/src/features/activity/RunPanel.tsx`](../web/src/features/activity/RunPanel.tsx) | 呈现运行步骤、缺失信息、补充与恢复操作 |
| 前端业务 | [`web/src/features/classroom/Assignments.tsx`](../web/src/features/classroom/Assignments.tsx) | 展示班级作业，支持提交或管理作业 |
| 前端业务 | [`web/src/features/classroom/Members.tsx`](../web/src/features/classroom/Members.tsx) | 管理成员名册、导入和班级 QQ 群相关操作 |
| 前端业务 | [`web/src/features/classroom/ParticipantTasks.tsx`](../web/src/features/classroom/ParticipantTasks.tsx) | 展示分配给参与者的任务并支持更新状态 |
| 前端业务 | [`web/src/features/dashboard/Analytics.tsx`](../web/src/features/dashboard/Analytics.tsx) | 显示组织大屏图表，处理 SSE 与出错后的轮询 |
| 前端业务 | [`web/src/features/dashboard/Favorites.tsx`](../web/src/features/dashboard/Favorites.tsx) | 展示当前账号收藏的活动 |
| 前端业务 | [`web/src/features/dashboard/Notifications.tsx`](../web/src/features/dashboard/Notifications.tsx) | 查询并订阅站内消息事件 |
| 前端业务 | [`web/src/features/dashboard/Portal.tsx`](../web/src/features/dashboard/Portal.tsx) | 展示个人工作台、班级待办及相关概况 |
| 前端业务 | [`web/src/features/knowledge/Knowledge.tsx`](../web/src/features/knowledge/Knowledge.tsx) | 提供知识资料列表、编辑和重索引交互 |
| 前端业务 | [`web/src/features/knowledge/Templates.tsx`](../web/src/features/knowledge/Templates.tsx) | 提供业务模板创建、维护和应用交互 |
| 前端组件 | [`web/src/components/DataState.tsx`](../web/src/components/DataState.tsx) | 统一呈现加载、错误和空结果状态 |
| 前端组件 | [`web/src/components/ExportActions.tsx`](../web/src/components/ExportActions.tsx) | 显示 CSV 导出操作并发起下载 |
| 前端组件 | [`web/src/components/Layout.tsx`](../web/src/components/Layout.tsx) | 构建页面框架及按角色显示导航 |
| 前端组件 | [`web/src/components/ProtectedRoute.tsx`](../web/src/components/ProtectedRoute.tsx) | 根据登录和角色状态控制前端路由进入 |
| 前端组件 | [`web/src/components/Toast.tsx`](../web/src/components/Toast.tsx) | 提供 Toast 状态上下文和通知组件 |
| 前端组件 | [`web/src/components/ValleyCharacterEditor.tsx`](../web/src/components/ValleyCharacterEditor.tsx) | 像素角色外观编辑、渲染及本地配置读取 |
| 前端组件 | [`web/src/components/ValleyIcon.tsx`](../web/src/components/ValleyIcon.tsx) | 渲染界面用的主题图标 |
| 前端组件 | [`web/src/components/WorkspacePet.tsx`](../web/src/components/WorkspacePet.tsx) | 工作台像素宠物的展示与交互 |
| 前端公共逻辑 | [`web/src/lib/activity-behavior.ts`](../web/src/lib/activity-behavior.ts) | 发送活动浏览、停留和分享等行为事件 |
| 前端公共逻辑 | [`web/src/lib/activity-view.ts`](../web/src/lib/activity-view.ts) | 提供运行状态展示、错误脱敏与问卷字段处理 |
| 前端公共逻辑 | [`web/src/lib/api.ts`](../web/src/lib/api.ts) | 封装 fetch、请求序列化、错误处理和数据加载 Hook |
| 前端公共逻辑 | [`web/src/lib/auth-policy.ts`](../web/src/lib/auth-policy.ts) | 定义登录后跳转、角色访问及改密相关的前端规则 |
| 前端公共逻辑 | [`web/src/lib/auth.tsx`](../web/src/lib/auth.tsx) | 管理登录态上下文、会话恢复和认证操作 |
| 前端公共逻辑 | [`web/src/lib/login-methods.ts`](../web/src/lib/login-methods.ts) | 封装前端登录方式数据及相关交互逻辑 |
| 前端公共逻辑 | [`web/src/lib/session-policy.ts`](../web/src/lib/session-policy.ts) | 判断会话失效等情况及前端处理策略 |
| 前端公共逻辑 | [`web/src/lib/utils.ts`](../web/src/lib/utils.ts) | 提供时间、展示格式等前端公共函数 |
| 前端类型 | [`web/src/types/analytics.ts`](../web/src/types/analytics.ts) | 定义数据大屏接口的 TypeScript 类型 |
| 前端类型 | [`web/src/types/generation.ts`](../web/src/types/generation.ts) | 定义生成来源、引用和生成元数据类型 |
| 前端类型 | [`web/src/types/index.ts`](../web/src/types/index.ts) | 集中定义账号、活动、草案、任务、表单等 API 类型 |
| 前端类型 | [`web/src/types/participation.ts`](../web/src/types/participation.ts) | 定义签到、反馈与参与统计 API 类型 |
| 前端样式 | [`web/src/styles/analytics-live.css`](../web/src/styles/analytics-live.css) | 大屏实时状态和相关界面样式 |
| 前端样式 | [`web/src/styles/analytics.css`](../web/src/styles/analytics.css) | 数据大屏布局、指标和图表样式 |
| 前端样式 | [`web/src/styles/global.css`](../web/src/styles/global.css) | 全局设计变量、基础样式及公共规则 |
| 前端样式 | [`web/src/styles/one-screen.css`](../web/src/styles/one-screen.css) | 视口内页面布局与内容适配样式 |
| 前端样式 | [`web/src/styles/stardew-home.css`](../web/src/styles/stardew-home.css) | 首页与入口的像素主题样式 |
| 前端样式 | [`web/src/styles/stardew.css`](../web/src/styles/stardew.css) | 应用像素主题的公共视觉样式 |
| 前端样式 | [`web/src/styles/valley-character.css`](../web/src/styles/valley-character.css) | 像素角色、服装和角色编辑器样式 |
| 前端样式 | [`web/src/styles/workspace.css`](../web/src/styles/workspace.css) | 工作台及其内容区域布局样式 |
| 前端构建 | [`web/.gitignore`](../web/.gitignore) | 定义前端构建目录等内容的 Git 忽略规则 |
| 前端构建 | [`web/index.html`](../web/index.html) | 为 Vite 的 React 应用提供 HTML 入口 |
| 前端构建 | [`web/package-lock.json`](../web/package-lock.json) | 锁定相应 Node 项目依赖的实际解析版本 |
| 前端构建 | [`web/package.json`](../web/package.json) | 定义相应 Node 项目的依赖、启动和测试脚本 |
| 前端构建 | [`web/tsconfig.json`](../web/tsconfig.json) | 配置前端 TypeScript 类型检查和编译 |
| 前端构建 | [`web/tsconfig.node.json`](../web/tsconfig.node.json) | 配置 Vite 等 Node 侧 TypeScript 文件 |
| 前端构建 | [`web/vite.config.ts`](../web/vite.config.ts) | 配置 Vite 构建和开发期服务 |
| AI 服务 | [`ai_service/__init__.py`](../ai_service/__init__.py) | 将 ai_service 标记为 Python 包 |
| AI 服务 | [`ai_service/chunker.py`](../ai_service/chunker.py) | 清理文本并按句子、长度与重叠窗口切分知识文档 |
| AI 服务 | [`ai_service/config.py`](../ai_service/config.py) | 读取 AI 服务端口、内网令牌和模型等环境配置 |
| AI 服务 | [`ai_service/draft_output.py`](../ai_service/draft_output.py) | 整理和校验模型生成的草案字段 |
| AI 服务 | [`ai_service/draft_time.py`](../ai_service/draft_time.py) | 解析自然语言时间，处理模糊或备选日期 |
| AI 服务 | [`ai_service/llm.py`](../ai_service/llm.py) | 发起模型请求，生成计划、草案、复盘与群回复，提供离线规则 |
| AI 服务 | [`ai_service/main.py`](../ai_service/main.py) | 注册 FastAPI 健康检查、规划、草案、嵌入和检索入口及内部令牌校验 |
| AI 服务 | [`ai_service/models.py`](../ai_service/models.py) | 定义 Pydantic 请求、输出和规划相关校验 |
| AI 服务 | [`ai_service/rag.py`](../ai_service/rag.py) | 生成或降级计算嵌入，按组织和模型配置检索相关分片 |
| AI 服务 | [`ai_service/requirements.lock`](../ai_service/requirements.lock) | 锁定 AI 服务 Python 运行依赖 |
| AI 服务 | [`ai_service/requirements.txt`](../ai_service/requirements.txt) | 声明对应 Python 环境需要安装的依赖 |
| QQ 网关 | [`qq-gateway/delivery-cache.mjs`](../qq-gateway/delivery-cache.mjs) | 合并相同幂等键的并发请求并缓存投递结果 |
| QQ 网关 | [`qq-gateway/gateway-http.mjs`](../qq-gateway/gateway-http.mjs) | 提供内部消息传输与投递查询 HTTP 接口 |
| QQ 网关 | [`qq-gateway/package-lock.json`](../qq-gateway/package-lock.json) | 锁定相应 Node 项目依赖的实际解析版本 |
| QQ 网关 | [`qq-gateway/package.json`](../qq-gateway/package.json) | 定义相应 Node 项目的依赖、启动和测试脚本 |
| QQ 网关 | [`qq-gateway/persistent-delivery.mjs`](../qq-gateway/persistent-delivery.mjs) | 将网关投递记录持久化以供重启后查询 |
| QQ 网关 | [`qq-gateway/server.mjs`](../qq-gateway/server.mjs) | 启动 QQ 网关，接收 QQ 连接与入站事件 |
| Flink 演示 | [`scripts/flink/activity-interest-app.sql`](../scripts/flink/activity-interest-app.sql) | 定义真实业务流的 Flink 去重、窗口聚合及 Kafka 输出 |
| Flink 演示 | [`scripts/flink/activity-interest-stream.sql`](../scripts/flink/activity-interest-stream.sql) | 定义模拟行为事件的 Flink 窗口演示和结果输出 |
| Flink 演示 | [`scripts/flink/app.ps1`](../scripts/flink/app.ps1) | 启动 Kafka/Flink 栈并部署真实业务 Flink SQL 作业 |
| Flink 演示 | [`scripts/flink/demo.ps1`](../scripts/flink/demo.ps1) | 写入模拟行为并检查 Flink 窗口结果 |
| 构建与运维 | [`.dockerignore`](../.dockerignore) | 将非构建输入排除在 Docker 构建上下文之外 |
| 构建与运维 | [`.env.example`](../.env.example) | 列出开发环境所需配置项和示例值 |
| 构建与运维 | [`.env.production.example`](../.env.production.example) | 列出生产部署所需配置项的模板 |
| 构建与运维 | [`.mvn/settings.xml`](../.mvn/settings.xml) | 提供容器内 Maven 构建使用的设置 |
| 构建与运维 | [`compose.cluster.yml`](../compose.cluster.yml) | 编排两个 Tomcat 应用实例、Nginx 和共享依赖 |
| 构建与运维 | [`compose.flink-app.yml`](../compose.flink-app.yml) | 使开发 API 可接入 Kafka 和 Flink 兴趣画像链路 |
| 构建与运维 | [`compose.flink.yml`](../compose.flink.yml) | 编排 Kafka 与 Flink 演示环境 |
| 构建与运维 | [`compose.prod.yml`](../compose.prod.yml) | 编排含 Caddy 入口的生产服务与卷 |
| 构建与运维 | [`compose.replication.yml`](../compose.replication.yml) | 叠加 PostgreSQL 主从物理流复制和应用只读连接 |
| 构建与运维 | [`compose.test.yml`](../compose.test.yml) | 编排隔离的跨服务验收测试环境 |
| 构建与运维 | [`compose.yml`](../compose.yml) | 编排开发单实例 API、AI、PostgreSQL、RabbitMQ 等服务 |
| 构建与运维 | [`deploy/docker/Dockerfile.ai`](../deploy/docker/Dockerfile.ai) | 构建运行 FastAPI 的 Python 镜像 |
| 构建与运维 | [`deploy/docker/Dockerfile.api`](../deploy/docker/Dockerfile.api) | 构建 React、打包 WAR，并放入外部 Tomcat 运行镜像 |
| 构建与运维 | [`deploy/docker/Dockerfile.gateway`](../deploy/docker/Dockerfile.gateway) | 构建运行 QQ 网关的 Node.js 镜像 |
| 构建与运维 | [`deploy/postgres/pg_hba.conf`](../deploy/postgres/pg_hba.conf) | 定义 PostgreSQL 客户端与复制连接认证规则 |
| 构建与运维 | [`deploy/postgres/setup-primary.sh`](../deploy/postgres/setup-primary.sh) | 初始化主库复制账号及其所需权限 |
| 构建与运维 | [`deploy/postgres/start-replica.sh`](../deploy/postgres/start-replica.sh) | 以主库基础备份初始化并启动 PostgreSQL 从库 |
| 构建与运维 | [`deploy/proxy/Caddyfile`](../deploy/proxy/Caddyfile) | 定义生产反向代理与访问入口 |
| 构建与运维 | [`deploy/proxy/nginx.conf`](../deploy/proxy/nginx.conf) | 定义双 Tomcat 轮询、故障转移、访问日志及 SSE 代理 |
| 构建与运维 | [`pom.xml`](../pom.xml) | 定义 Java 依赖、WAR 打包、前端资源纳入和测试构建 |
| 构建与运维 | [`requirements-test.lock`](../requirements-test.lock) | 锁定 Python 测试依赖 |
| 构建与运维 | [`requirements.txt`](../requirements.txt) | 声明对应 Python 环境需要安装的依赖 |
| 构建与运维 | [`scripts/backup-common.ps1`](../scripts/backup-common.ps1) | 提供备份和恢复共用的挂载、路径及归档校验 |
| 构建与运维 | [`scripts/backup.ps1`](../scripts/backup.ps1) | 备份数据库及持久化数据 |
| 构建与运维 | [`scripts/restore.ps1`](../scripts/restore.ps1) | 按恢复契约将备份数据导入空目标 |
| 构建与运维 | [`scripts/run.ps1`](../scripts/run.ps1) | 解析启动模式、运行 Compose 并等待服务就绪 |
| 构建与运维 | [`scripts/show-cluster.ps1`](../scripts/show-cluster.ps1) | 验证 Tomcat 轮询分流并可选演示故障切换 |
| 构建与运维 | [`start.bat`](../start.bat) | Windows 启动入口，转交项目 PowerShell 启动脚本 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/ActivityControllerRunLifecycleTest.java`](../src/test/java/com/activityassistant/controller/ActivityControllerRunLifecycleTest.java) | 验证补充运行输入与恢复接口正确委派给业务层 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/AgentControllerTest.java`](../src/test/java/com/activityassistant/controller/AgentControllerTest.java) | 验证 JSON 和 multipart 活动生成请求使用统一业务入口 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/AnalyticsControllerTest.java`](../src/test/java/com/activityassistant/controller/AnalyticsControllerTest.java) | 验证当前登录身份、时间与班级参数传给统计服务 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/ApiExceptionHandlerTest.java`](../src/test/java/com/activityassistant/controller/ApiExceptionHandlerTest.java) | 验证接口异常转换为预期 HTTP 错误 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/AuthControllerSecurityTest.java`](../src/test/java/com/activityassistant/controller/AuthControllerSecurityTest.java) | 验证改密清 Cookie、重新认证及管理员密码重置范围 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/ClusterControllerTest.java`](../src/test/java/com/activityassistant/controller/ClusterControllerTest.java) | 验证返回节点实例名和本地端口 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/DatabaseRoutingControllerTest.java`](../src/test/java/com/activityassistant/controller/DatabaseRoutingControllerTest.java) | 验证数据库分流状态接口的访问限制与响应 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/ExportControllerTest.java`](../src/test/java/com/activityassistant/controller/ExportControllerTest.java) | 验证 CSV 导出接口及下载响应 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/FileControllerTest.java`](../src/test/java/com/activityassistant/controller/FileControllerTest.java) | 验证文件接口请求处理及下载行为 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/LoginMethodsControllerTest.java`](../src/test/java/com/activityassistant/controller/LoginMethodsControllerTest.java) | 验证短信登录会话和微信扫码浏览器流程 |
| Java 测试 | [`src/test/java/com/activityassistant/controller/PageControllerTest.java`](../src/test/java/com/activityassistant/controller/PageControllerTest.java) | 验证首页跳转、缓存策略及登录页面 HTML 响应 |
| Java 测试 | [`src/test/java/com/activityassistant/persistence/ReplicaReadsTest.java`](../src/test/java/com/activityassistant/persistence/ReplicaReadsTest.java) | 验证事务使用主库、从库不可用时回退和相关计数 |
| Java 测试 | [`src/test/java/com/activityassistant/security/PasswordHasherTest.java`](../src/test/java/com/activityassistant/security/PasswordHasherTest.java) | 验证密码哈希往返校验与旧后端哈希兼容 |
| Java 测试 | [`src/test/java/com/activityassistant/security/SessionAuthenticationFilterTest.java`](../src/test/java/com/activityassistant/security/SessionAuthenticationFilterTest.java) | 验证强制改密期间的公开及认证路由准入 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ActivityBusinessFlowTest.java`](../src/test/java/com/activityassistant/service/ActivityBusinessFlowTest.java) | 验证活动业务流程中的条件与服务协作 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ActivityReactionServiceTest.java`](../src/test/java/com/activityassistant/service/ActivityReactionServiceTest.java) | 验证收藏重复提交和取消时对兴趣积分的影响 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ActivityRecommendationScheduleTest.java`](../src/test/java/com/activityassistant/service/ActivityRecommendationScheduleTest.java) | 验证定时推荐可以使用 Flink 兴趣得分 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ActivityReferenceTest.java`](../src/test/java/com/activityassistant/service/ActivityReferenceTest.java) | 验证 PDF、Word 等参考文档的文字提取、编码和大小限制 |
| Java 测试 | [`src/test/java/com/activityassistant/service/AgentDraftServiceTest.java`](../src/test/java/com/activityassistant/service/AgentDraftServiceTest.java) | 验证草案发布暂停、采用人工确认计划和负责人校验 |
| Java 测试 | [`src/test/java/com/activityassistant/service/AuthRegistrationDatabaseTest.java`](../src/test/java/com/activityassistant/service/AuthRegistrationDatabaseTest.java) | 用数据库验证注册的持久化行为 |
| Java 测试 | [`src/test/java/com/activityassistant/service/AuthRegistrationTest.java`](../src/test/java/com/activityassistant/service/AuthRegistrationTest.java) | 验证账号注册逻辑、输入及约束 |
| Java 测试 | [`src/test/java/com/activityassistant/service/AuthServiceSecurityTest.java`](../src/test/java/com/activityassistant/service/AuthServiceSecurityTest.java) | 验证改密成功撤销所有会话及错误密码处理 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ClassroomSecurityTest.java`](../src/test/java/com/activityassistant/service/ClassroomSecurityTest.java) | 验证跨组织成员导入、班级及 QQ 权限边界 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ConfirmedPlansTest.java`](../src/test/java/com/activityassistant/service/ConfirmedPlansTest.java) | 验证人工确认字段覆盖生成计划并保留有效任务、物料和表单结构 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ExportServiceTest.java`](../src/test/java/com/activityassistant/service/ExportServiceTest.java) | 验证数据导出范围与生成结果 |
| Java 测试 | [`src/test/java/com/activityassistant/service/FileServiceTest.java`](../src/test/java/com/activityassistant/service/FileServiceTest.java) | 验证文件服务上传、校验或权限相关规则 |
| Java 测试 | [`src/test/java/com/activityassistant/service/JobLeaseTest.java`](../src/test/java/com/activityassistant/service/JobLeaseTest.java) | 验证执行租约及任务继续执行的条件 |
| Java 测试 | [`src/test/java/com/activityassistant/service/KnowledgeChunkServiceTest.java`](../src/test/java/com/activityassistant/service/KnowledgeChunkServiceTest.java) | 验证分片向量按顺序持久化及重索引替换行为 |
| Java 测试 | [`src/test/java/com/activityassistant/service/LoginMethodsDatabaseTest.java`](../src/test/java/com/activityassistant/service/LoginMethodsDatabaseTest.java) | 验证验证码单次使用、用途区分、扫码浏览器绑定等数据库行为 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ManagementRulesTest.java`](../src/test/java/com/activityassistant/service/ManagementRulesTest.java) | 验证活动管理请求、字段及规则校验 |
| Java 测试 | [`src/test/java/com/activityassistant/service/orchestration/ActivityOrchestratorTest.java`](../src/test/java/com/activityassistant/service/orchestration/ActivityOrchestratorTest.java) | 验证按顺序执行工作流、复用完成步骤和避免重复副作用 |
| Java 测试 | [`src/test/java/com/activityassistant/service/orchestration/AgentProtocolTest.java`](../src/test/java/com/activityassistant/service/orchestration/AgentProtocolTest.java) | 验证上下文与结果输出的协议字段 |
| Java 测试 | [`src/test/java/com/activityassistant/service/orchestration/RunStatusTest.java`](../src/test/java/com/activityassistant/service/orchestration/RunStatusTest.java) | 验证状态值、解析及终止状态 |
| Java 测试 | [`src/test/java/com/activityassistant/service/orchestration/TaskIdentitySecurityTest.java`](../src/test/java/com/activityassistant/service/orchestration/TaskIdentitySecurityTest.java) | 验证同名用户通过账号 ID 区分、班级范围和历史计划身份处理 |
| Java 测试 | [`src/test/java/com/activityassistant/service/OutboundDeliveryServiceTest.java`](../src/test/java/com/activityassistant/service/OutboundDeliveryServiceTest.java) | 验证外部投递和状态处理 |
| Java 测试 | [`src/test/java/com/activityassistant/service/ParticipationRulesTest.java`](../src/test/java/com/activityassistant/service/ParticipationRulesTest.java) | 验证签到、反馈和开放设置的业务限制 |
| Java 测试 | [`src/test/java/com/activityassistant/service/QqAuthorizationTest.java`](../src/test/java/com/activityassistant/service/QqAuthorizationTest.java) | 验证群授权、绑定码、组织范围及跨组织拒绝 |
| Java 测试 | [`src/test/java/com/activityassistant/service/RecapPrivacyTest.java`](../src/test/java/com/activityassistant/service/RecapPrivacyTest.java) | 验证复盘流程的数据范围和隐私约束 |
| Java 测试 | [`src/test/java/com/activityassistant/service/RegistrationReplayTest.java`](../src/test/java/com/activityassistant/service/RegistrationReplayTest.java) | 验证重复报名请求的重放处理 |
| Java 测试 | [`src/test/java/com/activityassistant/service/RunLifecycleServiceTest.java`](../src/test/java/com/activityassistant/service/RunLifecycleServiceTest.java) | 验证补充信息、恢复条件及重试预算更新 |
| Java 测试 | [`src/test/java/com/activityassistant/service/RunPublicViewTest.java`](../src/test/java/com/activityassistant/service/RunPublicViewTest.java) | 验证运行信息的可见范围和对外响应 |
| Java 测试 | [`src/test/java/com/activityassistant/service/StorageServiceTest.java`](../src/test/java/com/activityassistant/service/StorageServiceTest.java) | 验证底层文件存储与读取规则 |
| Java 测试 | [`src/test/java/com/activityassistant/service/TemplateServiceTest.java`](../src/test/java/com/activityassistant/service/TemplateServiceTest.java) | 验证模板来源、合法结构及应用草案行为 |
| Java 测试 | [`src/test/java/com/activityassistant/support/CsvExportTest.java`](../src/test/java/com/activityassistant/support/CsvExportTest.java) | 验证 CSV 转义、编码或安全输出行为 |
| Java 测试 | [`src/test/java/com/activityassistant/support/PublicErrorsTest.java`](../src/test/java/com/activityassistant/support/PublicErrorsTest.java) | 验证凭据、SQL 及内部响应等敏感内容从公开错误中移除 |
| Java 测试 | [`src/test/java/com/activityassistant/support/RetryExecutorTest.java`](../src/test/java/com/activityassistant/support/RetryExecutorTest.java) | 验证瞬时失败重试和永久失败停止条件 |
| Java 测试 | [`src/test/java/com/activityassistant/support/TimesTest.java`](../src/test/java/com/activityassistant/support/TimesTest.java) | 验证时区、提醒时刻及 ICS 文本转换 |
| Java 测试 | [`src/test/resources/application.properties`](../src/test/resources/application.properties) | 为 Java 测试提供独立配置 |
| 前端测试 | [`web/tests/activity-view.test.mjs`](../web/tests/activity-view.test.mjs) | 验证活动展示、运行状态、错误和表单字段处理 |
| 前端测试 | [`web/tests/auth-policy.test.mjs`](../web/tests/auth-policy.test.mjs) | 验证前端角色准入、认证与改密跳转规则 |
| 前端测试 | [`web/tests/load-typescript.mjs`](../web/tests/load-typescript.mjs) | 帮助 Node 测试加载 TypeScript 源码 |
| 前端测试 | [`web/tests/session-policy.test.mjs`](../web/tests/session-policy.test.mjs) | 验证会话失效和权限拒绝的区分 |
| 前端测试 | [`web/tests/utils.test.mjs`](../web/tests/utils.test.mjs) | 验证前端公共格式化等辅助函数 |
| AI 测试 | [`tests_ai/conftest.py`](../tests_ai/conftest.py) | 提供 AI pytest 共用环境和测试准备 |
| AI 测试 | [`tests_ai/test_chunk_embed.py`](../tests_ai/test_chunk_embed.py) | 验证知识切分和生成分片嵌入的接口 |
| AI 测试 | [`tests_ai/test_chunker.py`](../tests_ai/test_chunker.py) | 验证分片边界、重叠及输入处理 |
| AI 测试 | [`tests_ai/test_generation_and_recap.py`](../tests_ai/test_generation_and_recap.py) | 验证 AI 生成结果和复盘处理 |
| AI 测试 | [`tests_ai/test_llm.py`](../tests_ai/test_llm.py) | 验证模型调用的处理及离线生成逻辑 |
| AI 测试 | [`tests_ai/test_rag_chunk_search.py`](../tests_ai/test_rag_chunk_search.py) | 验证知识分片的检索范围和结果处理 |
| AI 测试 | [`tests_ai/test_task_identity.py`](../tests_ai/test_task_identity.py) | 验证任务负责人账号身份的处理 |
| QQ 测试 | [`qq-gateway/delivery-cache.test.mjs`](../qq-gateway/delivery-cache.test.mjs) | 测试网关内存投递缓存和并发合并 |
| QQ 测试 | [`qq-gateway/persistent-delivery.test.mjs`](../qq-gateway/persistent-delivery.test.mjs) | 测试持久投递记录、恢复及重复请求 |
| 验收与 CI | [`.github/workflows/ci.yml`](../.github/workflows/ci.yml) | 配置 GitHub Actions 构建、测试、复制验收和报告归档 |
| 验收与 CI | [`scripts/check.ps1`](../scripts/check.ps1) | 运行项目跨语言测试、构建、Compose 检查与可选离线验收 |
| 验收与 CI | [`scripts/qa/e2e_offline.py`](../scripts/qa/e2e_offline.py) | 离线运行跨服务端到端业务验收 |
| 验收与 CI | [`scripts/qa/fixtures/Dockerfile.api-runtime`](../scripts/qa/fixtures/Dockerfile.api-runtime) | 用既有构建产物创建离线验收用的 API 镜像 |
| 验收与 CI | [`scripts/qa/fixtures/Dockerfile.api-runtime.dockerignore`](../scripts/qa/fixtures/Dockerfile.api-runtime.dockerignore) | 约束验收镜像的构建上下文 |
| 验收与 CI | [`scripts/qa/fixtures/offline-gateway.mjs`](../scripts/qa/fixtures/offline-gateway.mjs) | 为离线验收模拟 QQ 网关响应 |
| 验收与 CI | [`scripts/qa/smoke_check.py`](../scripts/qa/smoke_check.py) | 对已运行服务做基本 HTTP 冒烟检查 |
| 验收与 CI | [`scripts/qa/test_readwrite.py`](../scripts/qa/test_readwrite.py) | 验证真实 PostgreSQL 复制、从库分流、回退与恢复 |
| 验收与 CI | [`scripts/qa/verify_file_transfers.py`](../scripts/qa/verify_file_transfers.py) | 验收文件断点传输并记录结果 |
| 验收与 CI | [`scripts/test-backup-contract.ps1`](../scripts/test-backup-contract.ps1) | 验证备份恢复流程的安全边界和前置条件 |
| 文档与演示工具 | [`scripts/docs/export-system-design-docx.ps1`](../scripts/docs/export-system-design-docx.ps1) | 组织 Word 设计文档导出流程 |
| 文档与演示工具 | [`scripts/docs/export-system-design-docx.py`](../scripts/docs/export-system-design-docx.py) | 生成项目系统设计 Word 文档 |
| 文档与演示工具 | [`scripts/docs/export-system-design-images.ps1`](../scripts/docs/export-system-design-images.ps1) | 导出设计文档配套图片 |
| 文档与演示工具 | [`scripts/docs/generate-system-design-visio-fast.ps1`](../scripts/docs/generate-system-design-visio-fast.ps1) | 运行简化的 Visio 设计图生成流程 |
| 文档与演示工具 | [`scripts/docs/generate-system-design-visio.ps1`](../scripts/docs/generate-system-design-visio.ps1) | 生成系统设计 Visio 图稿 |
| 文档与演示工具 | [`scripts/docs/narrate_file_demo.py`](../scripts/docs/narrate_file_demo.py) | 生成文件传输演示的旁白音轨及相关素材 |
