# M4 · Docker 镜像交付与部署

## 交付边界

发布目录为课程工作区中的 活动管家-Docker交付-集成版，位于 Git 仓库上一级。交付前 11 个文件共 1,367,973,294 字节，其中 images.tar 为 1,367,961,088 字节。归档 SHA-256 为 11CF4448142DA685D343E90B944134F44CCAB4566B5F15F2626F24D411E304ED。没有把归档、业务卷、.env 或真实令牌提交到 Git。

构建输入为 f841a6d7b3c9e0fa595d75fe0ad8862e13b16e65（完成 M1/M2/M3/M5 的集成代码），M4 与 M6 仅新增交付、验收及文档文件。统一镜像前缀 aria-moon/，本轮标签 vf841a6d7b3c9-f1ce11。架构 linux/amd64，清单 manifest.json 记录完整 ID。每次导出产生唯一后缀，不覆盖同事的上游标签。

| 镜像 | 来源或用途 | ID 前 12 位 |
|---|---|---|
| api | Maven WAR + 原 Dockerfile.api 的 Tomcat 10.1/JDK 21 运行阶段，app1/app2 共用 | a64d03d1c110 |
| nginx | Dockerfile.nginx，Vite 静态文件与代理配置 | 0430e94a8dc1 |
| ai | Dockerfile.ai，FastAPI 及锁定依赖 | 6a0ea3ed2ee9 |
| pgvector | pgvector/pgvector:pg16 | 7b822b0aac60 |
| redis | redis:7-alpine | 7f7d30b7fdd0 |
| rabbitmq | rabbitmq:4-management-alpine | edcee80e7b2a |
| elasticsearch | docker.elastic.co/elasticsearch/elasticsearch:8.15.5 | 8870d5b7b862 |

## 操作与学习

1. 构建机用 Windows、PowerShell 7、Git、Node、Maven、JDK 21+ 和 Docker Desktop。仓库根执行 pwsh -File scripts/export-release.ps1 -Revision f841a6d -Destination ../新的空目录。构建时需要依赖缓存或网络。阅读 10–35 行的 git archive、npm ci、npm run build、mvn -B -DskipTests package 和 docker build。构建输入仅来自指定提交，不复制本机开发目录。首次容器内全量 Maven 预检下载慢，停止重复构建，交付改用构建机 Maven 缓存和原最终运行层。调试时修正 npm.cmd 和 --tag 的 PowerShell 参数传递。
2. 读 36–57 行。按 deploy/release/compose.template.yml 枚举镜像，docker image inspect → docker tag → docker save -o images.tar → Get-FileHash。不要把归档校验当作发送者身份验证。
3. 接收端解包后运行 start.cmd 或 pwsh -File deploy.ps1 Start，先对照 SHA256SUMS，再 docker load -i images.tar，逐项对照镜像 ID、Compose 引用列表及清单。首次生成本地 .env，随机数据库、消息队列及服务间口令独立。启动参数 up -d --no-build --pull never --wait。默认浏览器地址 http://127.0.0.1:18080 ，首次创建管理者、组织，登录后创建班级。stop.cmd 停服务保留卷，status.cmd 看健康。
4. 实测 Windows Docker Desktop 29.7.2、Compose 5.5.0，Linux 容器约 15.42 GiB 内存。建议至少 8 GB 可用内存和 15 GB 空闲磁盘，未测最低配置。测试项目 ariareleaseqa 使用 39380/39381/39382，独立卷、网络及临时账号，同一引擎保留已有镜像缓存。禁止拉取和构建，仅本地加载。不含可选 QQ、Kafka/Flink、读副本或外置模型。LLM_API_KEY 等需部署者自配，模型调用依赖网络。

## 验收

DK-01～04 验证构建、标签、docker save 与校验值，测试用伪造校验值的小文件在导入前被拒绝。DK-05～08 通过 Windows PowerShell 调用 deploy.ps1 Start -Project ariareleaseqa。SHA256 OK，Loaded image 共七条，首次生成卷且八个服务均 healthy。DK-09、10 执行 node scripts/qa/cluster-chat.cjs 和 node scripts/qa/cluster-http.cjs，初始化、登录、建班、两个方向通知、三个心跳、静态缓存、SSE 首帧和文件往返通过，后端地址 192.168.176.7 和 .8。DK-11 用临时 Node 驱动经 API 写唯一消息，docker compose -p ariareleaseqa -f compose.yml restart postgres，再执行 up -d --wait --no-build --pull never。重登前后记录为 persistence write 3 unique marker OK、persistence read 3 unique marker OK。复测脚本见 M6。
DK-12 检查 Git 构建输入、交付文件名、镜像构建范围及 .env.example。真实数据库目录与环境文件不在构建清单内。运行时 .env 不随包分发。DK-13 按交付 README 对应命令验证，未在第二台机器测试。
