# M2 · Nginx 动静分离与集群验收

## 从 WAR 到独立前端

原先 deploy/docker/Dockerfile.api 把 web/dist 放进 WAR，所有路径转发 Tomcat。保留该打包路径供直连及单节点使用。compose.cluster.yml 的 nginx.build 现在使用 deploy/docker/Dockerfile.nginx 第 1–10 行，Node 22 执行 npm ci、npm run build，将 Vite 输出复制到 Nginx 1.27 的 /srv/portal。开发 Compose 保留原配置挂载，交付镜像内含同一份配置。

## 路由与教学顺序

1. 对照 web/src/App.tsx 和 deploy/proxy/nginx.conf 第 49–57 行。入口白名单包括 /、index.html、login、privacy、search、portal、chat、assignments、participation、workspace、settings、my-files、discover、my-tasks、activity-tasks、my-notifications、favorites、agent、knowledge、logs、templates、members、analytics、activity、activity/单段、forms/单段。查询串不参与匹配，根页由 React 导航。入口 no-cache，保留防嵌入、内容类型、来源与 CSP 头。
2. 第 28–31、58–63 行。/assets/ 与 favicon.svg 在本地查找，缺失返回 404。Vite 顶层八位指纹名缓存一年 immutable，其余 300 秒。新增页面要更新白名单，新增无指纹文件应避免仿用指纹命名。
3. 第 71–102 行。/analytics/stream 与 /notifications/stream 关闭代理缓冲和缓存，/ws/chat 精确匹配并保留 Upgrade、Connection、Host 与端口。其余请求走第 103–128 行，包括 /auth、/api、/files、/classes、/activities、/public、/forms/id/registrations、/health 和未知请求。禁止通配回退到 HTML。
4. 第 33–40、122–123 行。共享 zone 维护双节点轮询状态，10 秒两次失败暂时摘除，超时后被动试探。最多两次上游尝试，未开启 non_idempotent，不重放已发送的 POST。X-Upstream-Addr 可能列多个地址，最后一跳为实际接管者。

## 运行证据

Windows Docker Desktop 同一引擎。独立 ariam2qa 双 Tomcat，使用集成 WAR、共享测试密钥卷、上传卷与 PostgreSQL，挂载 web/dist 和本次配置。测试工具需要 Node 24、可导入的 Playwright 和 Chrome。QA_PASS 仅放在环境中。端口 QA_PORT 默认 39280，两个节点为相邻端口。只在专用测试环境设置 QA_PROJECT 并使用 --fault。

| 编号 | 操作与预期 | 实测 |
|---|---|---|
| NG-01、02、05、12 | node scripts/qa/cluster-http.cjs 核对入口、深层刷新、MIME 和缓存 | 通过。首页 200、nginx-static、no-cache。/activity/test、/forms/test、/chat 同入口。index-DAix1ufW.js 为 application/javascript，index-b4IqG-dD.css 为 text/css，均 immutable，favicon 300 秒 |
| NG-03 | docker stop -t 2 ariam2qa-app1-1 ariam2qa-app2-1 后执行上述脚本加 --static，再 docker start 两节点 | 通过，static OK，缺失 JS 返回 404 |
| NG-04、06、07 | node scripts/qa/cluster-chat.cjs --fault，再运行 HTTP 脚本 | app2 停机，代理从 .4 切到 .3，恢复后 12 次 /auth/status 可见 192.168.160.3 和 .4 |
| NG-08、09 | 同一故障演练检查 M1 | 三次 101、双向 cross ok、three heartbeats OK、failover and gap OK 2 1，补回一次 |
| NG-10、11、13 | HTTP 脚本读取 SSE、POST /files/batch 并比对下载内容、访问缺失 API | SSE 首帧 25 字节，file round trip OK，未知 API 403。只测首帧，未测长期延迟 |

docker compose -f compose.cluster.yml config -q 与 nginx -t 通过。测试时仅启用相关组件，完整交付复测见 M4、M6。
