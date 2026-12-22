# 活动管家（Activity Assistant）

面向班级和社团的活动协作平台：管理者用自然语言描述事务，系统生成可编辑草案，并在确认后完成作业收集、活动报名、任务分工、班级群聊通知、日历提醒和复盘。

活动详情支持报名容量、截止与关闭、取消报名、整体取消和改期；任务支持说明、期限、优先级、前置依赖、待分配及改派。变更记录显示通知状态并支持失败重试，参与者按账号收到站内通知。管理操作及并发边界见 [API 文档](docs/API.md)。

系统边界、部署模式与已知限制见 [架构说明](docs/ARCHITECTURE.md)，团队职责见 [协作分工](docs/TEAM.md)。

组织权限、教务工作台、活动状态字典、JWT、Redis 和紧急联系电话加密的使用与部署见 [权限与安全配置](docs/WORKSPACE_SECURITY.md)。学习实现原理可跟着 [八项功能动手教程](docs/SECURITY_WALKTHROUGH.md) 操作。管理者保存角色和权限后，已登录的电脑和手机会自动同步。备份时请单独保管密钥。

## 项目结构

| 路径 | 用途 |
| --- | --- |
| [`src/main/`](src/main/) | Spring Boot 后端，Java 包按接口、服务和持久化分层，资源目录包含 Flyway 迁移 |
| [`web/`](web/) | React 前端，业务页面按领域放在 `src/features/` |
| [`ai_service/`](ai_service/) | FastAPI 服务，负责 AI 推理、知识切分和 RAG 检索 |
| [`deploy/`](deploy/) | 容器镜像定义、反向代理配置和 PostgreSQL 复制配置 |
| [`scripts/`](scripts/) | 启动、检查、备份、恢复和迁移入口，`qa/` 管理验收与测试夹具，`flink/` 管理流处理演示，`docs/` 管理文档生成工具 |
| [`docs/`](docs/) | 接口、架构、部署与交付资料 |

Java、前端和 AI测试分别位于 `src/test/`、`web/tests/`和 `tests_ai/`。后端分层见 [项目结构图](docs/diagrams/spring-boot-project-structure.png)。

根目录的 `compose.yml` 用于本地单机，`compose.cluster.yml` 用于双 Tomcat，`compose.prod.yml` 用于生产，`compose.test.yml` 用于隔离测试。读写分离通过 `compose.replication.yml` 叠加。Kafka 与 Flink 的演示和业务接入步骤见 [部署说明](docs/DEPLOYMENT.md#9-kafka--flink-兴趣特征演示)。

## 课程交付资料索引

1. [功能分析与需求](docs/REQUIREMENTS.md)：角色、用例、业务规则和验收目标。
2. [接口说明](docs/API.md)：现有浏览器与内部 API、状态、权限和并发契约。
3. [详细设计](docs/DESIGN.md)：模块、关键流程、一致性、安全与界面规范；配合 [架构说明](docs/ARCHITECTURE.md)。
4. [安装部署与镜像交付](docs/DEPLOYMENT.md)：三种部署、环境、WAR/镜像及持久化边界。
5. [操作手册](docs/USER_GUIDE.md)：管理者、参与者和公开报名者的操作流程。
6. [源码说明](docs/SOURCE_GUIDE.md)：代码入口、模块与测试位置。
7. [数据库脚本说明](docs/DATABASE.md)：数据关系、约束、迁移脚本和历史导入。

团队分工见 [TEAM](docs/TEAM.md)，开发约定见 [DEVELOPMENT](docs/DEVELOPMENT.md)。资料描述当前实现与交付方式，具体环境的验收结果另附证据。

## 当前架构

```text
                         ┌──> Tomcat app-1 :8080 ──┐
浏览器 ──> Nginx :18080 ─┤                         ├──> PostgreSQL 16 + pgvector
                         └──> Tomcat app-2 :8080 ──┤
                                                   └──> FastAPI AI :8000
```

- **Nginx**：集群统一入口，使用轮询把请求分给两个 Tomcat；节点失败时自动切换。
- **Tomcat 11.0.30 × 2**：分别运行同一份活动管家 WAR，包含 React 前端和 Spring Boot API。
- **Spring Boot**：负责 React 前端托管、Spring Security、账号/组织/班级、作业、活动、表单、文件、审计、持久化任务队列和定时提醒。
- **FastAPI**：仅提供带内部令牌的 AI、Agent 推理和 RAG 接口，不承载浏览器业务 API，也不产生业务副作用。
- **PostgreSQL + pgvector**：唯一数据库。Flyway 创建业务表和 `rag_documents` 向量表。
- **Elasticsearch 8.15**：全文检索、联想、纠错高亮、语义 kNN 和千万级深分页演示。
- **React 前端**：Vite + React + TypeScript 单页应用，源码位于 `web/`，构建产物 `web/dist` 由 Spring Boot 打包托管（同源，原接口路径不变）。

服务间调用使用 `AI_INTERNAL_TOKEN`。模型未配置时，AI 服务使用确定性的离线规则；未配置嵌入模型时，RAG 使用本地哈希向量作为开发降级方案。

## 搜索与日志

管理者侧边栏提供“全局搜索”和“日志中心”：支持全文、联想、纠错高亮、语义 kNN、
千万级 `search_after` 深分页，以及操作、错误、登录、业务审计和用户行为日志。

- 搜索设计与演示：[Elasticsearch 搜索说明](docs/ELASTICSEARCH.md)
- 异常与日志设计：[日志与行为分析](docs/LOGGING.md)

## 快速启动

需要 Docker Desktop。复制配置并启动：

```powershell
Copy-Item .env.example .env
start.bat
```

默认启动两个外部 Tomcat 和一个 Nginx，访问 <http://127.0.0.1:18080/>。
首次访问会要求创建管理者、组织和登录密码。完整集群说明见
[docs/TOMCAT_CLUSTER.md](docs/TOMCAT_CLUSTER.md)。

Windows 也可以双击 `start.bat`，或执行：

```powershell
start.bat -NoBrowser
start.bat -Build
start.bat -Single -Port 8080
```

`start.bat` 默认启动集群并使用已有镜像，不会重复构建。修改源码、`pom.xml`、
前端文件或 Dockerfile 后，使用 `start.bat -Build`。Maven、npm 和 pip 依赖会使用
Docker 持久缓存。`-Single` 选择单实例开发模式。

直接使用 Compose 启动集群：

```powershell
docker compose -f compose.cluster.yml up -d
```

常用检查：

```powershell
docker compose -f compose.cluster.yml ps
docker compose -f compose.cluster.yml logs -f app1 app2 nginx
Invoke-RestMethod http://127.0.0.1:18080/health/ready
Invoke-RestMethod http://127.0.0.1:18080/cluster/node
Invoke-RestMethod http://127.0.0.1:8000/health/ready
```

## 手机号与邮箱登录

先用用户名和密码登录，在「设置 → 账号 → 登录方式」输入当前密码并验证中国大陆手机号或邮箱。绑定后即可用对应的 6 位验证码登录原账号，也可在同一处更换或解绑。验证码 5 分钟内有效，同一手机号或邮箱每 60 秒可申请一次。

忘记密码时，在「密码登录」选择「忘记密码？」，用已绑定的手机号或邮箱获取找回码并设置新密码。登录码与找回码不能混用。重置成功后，所有设备都要重新登录。未绑定的组织成员可以联系管理者重置临时密码。

短信和邮件可分别启用。将配置写入后端运行环境，使用 Compose 时填写 `.env` 或生产环境的 `.env.production`，然后重新创建后端容器。登录页保留密码、手机号和邮箱三个入口。服务未配置时，选择对应入口可查看说明，无法发送验证码。

- 短信登录使用阿里云号码认证服务，需提供获准的签名和含 `code`、`min` 变量的验证码模板。设置 `SMS_ACCESS_KEY_ID`、`SMS_ACCESS_KEY_SECRET`、`SMS_SIGN_NAME`、`SMS_TEMPLATE_CODE`。指定认证方案时再设置 `SMS_SCHEME_NAME`。RAM 凭据需要 `dypns:SendSmsVerifyCode` 权限。[阿里云接入指南](https://help.aliyun.com/zh/pnvs/use-cases/sms-verify-for-individual-developers)
- 邮箱登录通过 SMTP 发信。设置 `MAIL_HOST`、`MAIL_USERNAME`、`MAIL_PASSWORD` 和发件地址 `MAIL_FROM`，可用 `MAIL_FROM_NAME` 指定发件人名称。默认使用 `MAIL_PORT=465` 和 `MAIL_SSL=true`。若服务商要求 STARTTLS，按其要求设置端口，并设 `MAIL_SSL=false`、`MAIL_STARTTLS=true`。

后端启动时由 Flyway 应用数据库迁移，包括邮箱登录所需的表。自行部署反向代理时，由代理覆盖客户端提交的转发地址头，以保证按 IP 限流有效。

### 微信扫码接口配置

当前登录页未提供扫码入口。使用后端微信接口时，需在[微信开放平台](https://open.weixin.qq.com/)为已审核的网站应用开通微信登录，将授权回调域设为站点域名，并设置 `WECHAT_APP_ID` 和 `WECHAT_APP_SECRET`。站点须使用公开 HTTPS，回调为 `https://<域名>/auth/wechat/callback`。生产 Compose 由 `DOMAIN` 生成 `PUBLIC_BASE_URL`。自行部署时设置 `PUBLIC_BASE_URL=https://<域名>` 和 `COOKIE_SECURE=true`。

## 本地开发

业务后端要求 JDK 21：

```powershell
mvn test
mvn spring-boot:run
```

AI 服务要求 Python 3.11+：

```powershell
python -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install -r requirements.txt
python -m uvicorn ai_service.main:app --reload --port 8000
python -m pytest tests_ai -q
```

Spring Boot 本机运行时仍需要 PostgreSQL 和 AI 服务。可只启动依赖：

```powershell
docker compose up -d postgres rabbitmq ai
$env:SPRING_DATASOURCE_URL="jdbc:postgresql://127.0.0.1:55432/activity"
mvn spring-boot:run
```

## AI 与 RAG 内部接口

以下接口只供 Spring Boot 或受信任的运维任务调用，必须携带 `X-Internal-Token`：

- `POST /internal/ai/plan`：生成结构化活动方案。
- `POST /internal/ai/analyze-work-request`：识别作业、通知、问卷或复杂活动并生成草案。
- `POST /internal/ai/recap`：根据数据库提供的真实统计生成复盘。
- `POST /internal/ai/reply`：结合活动上下文和 RAG 回答活动问题。
- `POST /internal/ai/chunk`：按句子边界和重叠窗口切分知识文档。
- `POST /internal/ai/chunk-embed`：切分并批量生成每个分片的向量。
- `POST /internal/ai/embed`：生成知识文档向量，仅返回计算结果。
- `POST /internal/rag/search`：按组织隔离执行 pgvector 检索。

知识文档写入统一走 Spring Boot 的 `POST /knowledge/documents`；Spring 校验当前组织和管理者权限、调用 AI 生成整篇兼容向量及有序分片向量，然后把文档写入 `rag_documents`、把分片写入 `rag_document_chunks`。FastAPI 不写业务数据。旧资料可以通过 `POST /knowledge/documents/{id}/reindex` 使用当前Embedding配置重新索引。

示例：

```powershell
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
Invoke-RestMethod http://127.0.0.1:8080/auth/login -Method Post -WebSession $session -ContentType application/json -Body '{"username":"manager","password":"your-password"}'
$body = @{source="安全手册"; content="户外活动必须准备应急联系人"; metadata=@{kind="policy"}} | ConvertTo-Json
Invoke-RestMethod http://127.0.0.1:8080/knowledge/documents -Method Post -WebSession $session -ContentType application/json -Body $body
```

生产环境应配置真正的嵌入服务（`EMBEDDING_BASE_URL`、`EMBEDDING_API_KEY`），并确保维度与迁移中的 `vector(1536)` 一致。

## 生产部署

```powershell
Copy-Item .env.production.example .env.production
docker compose --env-file .env.production -p activity-prod -f compose.prod.yml up -d --build
```

Caddy 只反向代理 Spring Boot。FastAPI 和 PostgreSQL 均不直接暴露公网端口。备份须先停止所选项目除 PostgreSQL 外的所有服务，显式传入 Compose 文件和真实项目名；恢复只允许新隔离项目的空数据库与空附件/日志卷。可复制的停写、备份和恢复流程见 [部署说明](docs/DEPLOYMENT.md#6-持久化升级与恢复)，默认备份位于仓库外且不归档 `.env`。

本地 Compose 将 `data/uploads` 直接挂载给 Spring Boot。从本地切换到生产部署时，附件需要单独迁移到生产的 `uploads_data` 命名卷。

统一检查使用 `pwsh -File scripts/check.ps1 -WithE2E`，无 Docker 时传 `-SkipDocker`；运行环境、离线边界和测试项目清理说明见 [开发规范](docs/DEVELOPMENT.md#统一检查入口)。

## 业务与运维说明



知识库页面支持组织资料列表、详情、编辑/删除和检索来源；公共资料只读。生成建议显示模型/离线模式、检索状态和来源版本，离线模板不默认猜日期。旧资料向量来源不明时须编辑保存重新索引。

活动详情的复盘保存版本、聚合快照与降级信息，刷新/重登可查历史；只把聚合数据交给模型，整个AI服务断开也有本地兜底。生成复盘和结束活动分别操作，结束会关闭报名与未发送提醒。契约见 [API](docs/API.md#复盘版本与独立结束活动)。

## 签到、导出与业务模板

活动详情可开放签到与反馈并查看到场、缺席和评分分布；成员从“签到与反馈”页（`/participation`）操作本人记录。两项默认关闭，就绪时保存开放设置会追加当前有效成员；结束后只可反馈且不追加成员，反馈须先签到。复盘使用到场和评分聚合，反馈原文不进入模型。

活动详情提供报名和任务 CSV，待办管理提供未交名单 CSV；下载检查当前组织权限，支持中文 BOM、历史答案及公式注入防护。管理者从“业务模板”（`/templates`）选择内置/本组织模板，或从自己的草案/活动提取脱敏结构，再编辑通用内容并应用到班级。应用只创建待确认草案，须补全日期和负责人后自行确认发布。完整契约见 [API 文档](docs/API.md#签到反馈与参与统计第七阶段)。

## 文件传输与录屏验收

文件传输 API 的验证方式和历史课堂演示记录见 [文件传输验收](docs/FILE_TRANSFER_DEMO.md)。作业附件通过「作业与待办」提交和下载。

## 数据库读写分离

支持 PostgreSQL 一主一从流复制。先在 `.env` 设置独立的 `DB_READ_PASSWORD` 和 `DB_REPLICATION_PASSWORD`，再执行 `start.bat -ReadWriteSplit -Build`。只读从库承接经过同步屏障检查的活动列表、执行/投递/变更记录和通知查询；写入、权限与事务仍走主库，从库异常自动回主库。默认启动仍为单库。启用、验证、升级和备份边界见 [读写分离手册](docs/READ_WRITE_SPLIT.md)。

管理者可从「活动与作业 → 活动管理」选择发布活动或布置作业，勾选通知后消息会进入所选班级的站内群聊。学生可点击群内「查看作业」提交，管理者可在「作业管理」查看进度并催交。
