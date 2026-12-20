# 活动管家 · 双节点离线部署

Windows 64 位，PowerShell 7 推荐，Docker Desktop Linux amd64 容器，Compose v2 须支持 up --wait 和 --pull never。实测 Docker 29.7.2，建议为 Docker 分配 8 GB 以上内存，磁盘空闲至少 15 GB。事先确认整个包来自可信来源，SHA256SUMS 仅供传输完整性检测。

1. 复制整个目录，保留文件名及字节。双击 start.cmd，或运行 pwsh -File deploy.ps1 Start。校验全部文件、导入、核对镜像 ID、生成本机 .env，再从本地镜像启动。初次等待数分钟。仅校验或导入用 Check 或 Import。端口冲突可在自动生成的 .env 修改 APP_PORT、APP1_PORT、APP2_PORT 后重试。避免同名环境变量覆盖。不要将含 GENERATE_ 占位符的模板直接作为 .env。
2. 打开 http://127.0.0.1:18080，按初始化页面创建管理员、组织与独立强口令，登录创建班级。18081/18082 是仅本机访问的应用测试端口。用 status.cmd 查看八个服务是否健康。stop.cmd 停止但保留卷。再次启动保留 .env 和原项目名。不要删除数据库、上传、密钥卷或转发生成的 .env。不同部署使用独立目录、端口与 -Project 参数。
3. 内含 PostgreSQL、Redis、RabbitMQ、Elasticsearch、AI、两个 Tomcat 和 Nginx。模型推理需自行配置 LLM_API_KEY、相应服务与联网条件。未打包 QQ 网关、Kafka/Flink、读副本或独立恢复实验。启动不拉取、不构建。故障查看 docker compose -p aria-delivery -f compose.yml logs --tail 60，分享前脱敏。
