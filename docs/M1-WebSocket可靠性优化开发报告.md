# M1 · 班级群聊可靠性优化开发报告

基线为本地 main 的 5dac725，开发分支为 feature/m1-chat-reliability。开始时工作区干净，本地落后 origin/main 两个提交。本次按本地代码开发，未合并队友分支。以下行号对应本次交付版本，Java 包根为 src/main/java/com/activityassistant。

## 1. 原有实现与问题

用户选择班级后，Conversation 按 room.id 创建独立组件。浏览器携带现有会话访问 /ws/chat?classId=…，后端检查登录身份和班级归属。每个 Tomcat 只持有本机 WebSocket 会话。服务端登记连接后立即发 messages_changed，浏览器据此调用有权限检查的 HTTP 接口读取正文。POST 带 client_message_id，服务端锁班级并按发送人和客户端 ID 查重。

原来 onclose 后固定等待 2500 ms（1008 除外）。没有应用心跳，网络半断开时可能一直显示在线。重连后的补查依赖登记通知或 15 秒轮询。原来的 pending/syncing 已能合并并发请求，满 100 条会继续查询，但直接拼接数组无法消除重叠页。连接状态只有一个布尔值。

数据库脚本 src/main/resources/db/migration/B19__business_schema.sql 第 787–809 行定义消息表和触发器。事务提交后 PostgreSQL 通知两个节点，通道名 class_chat_changed，载荷为班级 ID。每个节点用专用连接 LISTEN，转成本进程 Spring 事件。群聊广播不依赖 RabbitMQ，断线期间的正文保留在 PostgreSQL。

## 2. 设计与行为变化

| 原有行为 | 本次实现 | 设计理由 |
|---|---|---|
| 只等关闭事件 | 握手限时 10 秒。打开后每 20 秒发文本 ping，10 秒内须收到文本 pong | 发现半开连接。messages_changed 无法抵消超时。心跳只经过本机带并发保护的会话，不进业务库 |
| 固定间隔 | 从第 0 次起，基数 min(1000 × 2^n, 30000) 毫秒，乘 [0.8, 1) 再四舍五入 | 保留随机性，最大 30 秒。第六次起约 24–30 秒 |
| 无稳定性判定 | 第一轮有效 pong 后清零，刚打开就断开继续累计 | 避免短连循环。握手、心跳和重试定时器各有明确归属 |
| 回调可能迟到 | detach 先解除引用再关闭，回调检查当前连接。error 后使用浏览器 close 事件统一调度 | 保留关闭码，避免超时与关闭双重重试。1008、4401、4403 或同步 HTTP 401/403 停止当前会话。浏览器通常不暴露被拒握手的 HTTP 状态，不能把所有 1006 都认作权限错误 |
| 等待首次通知 | onopen 主动 sync，保留通知、发送成功回调和 15 秒轮询 | WebSocket 暂停时仍可 HTTP 收发。浏览器 offline 暂停重连，online 立即尝试 |
| 直接拼接 | 班内 sequence 去重升序，历史页也走同一合并函数 | 当前班级同一序号仅显示一次。增量单请求串行，忙时置 pending，失败保留旧游标，切班取消在途同步 |
| 在线或连接中 | 原 status 行显示正在连接、已建立、异常倒计时、正在重连、离线或权限停止 | HTTP 错误单独展示，输入框不受 WebSocket 状态限制 |

## 3. 修改文件索引

| 相对路径 | 最终行号 | 关键入口及改动 | 答辩重点 |
|---|---|---|---|
| web/src/features/activity/chat-reliability.ts | 1–172 | retryDelay 11–15，mergeMessages 17–22，startChat 24–172。清理 37–58，同步 61–88，网络与重试 90–114，连接与心跳 116–164 | 必讲 |
| web/src/features/activity/ClassChat.tsx | 4、58、69–90、106、147 | Conversation 接入连接控制，loadOlder 合并历史页，展示连接状态 | 必讲 |
| src/main/java/com/activityassistant/config/ClassChatSocketConfig.java | 99–105 | ClassChatSocket.handleTextMessage 本地回复 pong | 必讲 |
| web/tests/chat-reliability.test.mjs | 1–158 | setup、可控时钟、假连接和分页并发等 8 个用例 | 重点 |
| src/test/java/com/activityassistant/config/ClassChatSocketTest.java | 1–45 | heartbeatIsLocalAndBusinessNotificationsStillCheckAccess 验证心跳无业务调用、后续通知仍鉴权 | 重点 |
| docs/M1-WebSocket可靠性优化开发报告.md | 1–87 | 设计、证据与学习指引 | 辅助 |

## 4. 六条调用链

1. **握手**　ClassChat.tsx 的 Conversation → chat-reliability.ts 的 startChat → connect → 浏览器 WebSocket → deploy/proxy/nginx.conf 的 location = /ws/chat 转发 Upgrade → config/ClassChatSocketConfig.java 的 registerWebSocketHandlers 注册的 beforeHandshake → service/ClassChatService.java 的 canEnter → ClassChatSocket.afterConnectionEstablished → connections.put → notifyClient。成功升级返回 101。普通 200 无法让浏览器触发 onopen。
2. **心跳**　connect 的 current.onopen 启动 interval → current.send('ping') → ClassChatSocket.handleTextMessage → connection.session().sendMessage → current.onmessage 收到 pong → 取消 deadline 并清零 attempts。这里使用应用文本消息，浏览器可以直接观察。
3. **失联**　deadline 到期或 current.onclose → retry → detach → retryDelay(attempts++) → setTimeout → connect。若旧 close 在新连接建立后才到达，current !== socket 直接返回。离开页面时 Conversation 的 effect 清理调用 stop。
4. **补偿**　current.onopen → sync → Conversation 的 read → web/src/lib/api.ts 的 api → controller/ClassChatController.java 的 messages → ClassChatService.messages → mapper/ClassChatMapper.java 的 after → append → mergeMessages。首次 latest 取最近 30 条，before 向前翻 30 条，after 按升序取最多 100 条。首次进入只显示近期历史，本次没有增加跨刷新游标存储。
5. **跨节点**　Conversation.send → ClassChatController.send → ClassChatService.send → ClassChatMapper.lockClass / byClientId / nextSequence / insertMessage → trg_class_chat_changed → notify_class_chat_changed() → pg_notify → 两节点 service/AnalyticsNotifier.java 的 listenLoop → dispatch → events.publishEvent → ClassChatSocket.messagesChanged → notifyClient 重新检查身份和班级 → messages_changed → sync。
6. **故障恢复**　原节点退出 → current.onclose 或心跳 deadline → retry → connect 重新访问同一 Nginx 地址 → 存活节点 beforeHandshake 和 afterConnectionEstablished → onopen 调用 sync 读取共享库。原 TCP 连接不会迁移。若第一次升级失败，继续退避。

## 5. 验收与证据

### 5.1 环境和命令

- Node 24.12、Maven 3.9.11、JDK 24（编译目标 21）。web 目录执行 npm run build 通过，npm test 共 28 通过，含 8 个新增时钟与请求模拟用例。
- 仓库根执行 mvn -o test 共 284 项，281 通过，0 失败，3 跳过。新增 ClassChatSocketTest 1 项通过。AuthRegistrationDatabaseTest 和 LoginMethodsDatabaseTest 缺少 registration.test.jdbc、login.test.jdbc 系统属性，共跳过 3 项。首次定向测试因测试包目录未建而未找到用例，建立目录后全量运行已包含该用例。
- mvn -o -DskipTests package 成功。原 target 中有旧 V1–V12 文件，因此另将 src、pom.xml、.mvn 和 web/dist 复制到 target/m1local 后从空构建目录再次打包，实际集群使用第二份 WAR。
- 临时测试命令为 docker compose -p m1ws523 -f target/m1local/compose.yaml up -d --pull never 和 node target/m1local/live.cjs。临时编排和本机 Playwright 驱动未纳入仓库，以上是执行记录。复测时可按下方步骤使用独立集群。双 Tomcat 10.1/JDK 21 分别映射 127.0.0.1 的 39181、39182，Nginx 1.27 使用项目原配置映射 39180，共享临时 pgvector/pgvector:pg16，数据库目录用 tmpfs。关闭无关 RabbitMQ 功能，保留原认证和班级权限检查。未运行完整 AI、QQ 或生产环境。
- 首轮测试脚本只等待 18 秒，未到 20 秒心跳周期。第二轮观察 40 秒，心跳通过，但脚本将 Nginx 多跳 X-Upstream-Addr 当成单值，断言超时。修正为读取最后一跳并重跑。上述为测试工具问题，未放宽业务校验。

### 5.2 场景结果

| 编号 | 方式 | 最终证据与结论 |
|---|---|---|
| WS-01 | Chrome 实测 | 两个直连页面和代理页面均收到 101。HTTP 200 假升级仅作协议分析，未另建伪服务 |
| WS-02 | 实测＋Java 单测 | 三页均有 >ping、pong。Mockito 验证心跳无 AuthService、ClassChatService 调用，未知文本无响应 |
| WS-03 | 前端模拟 | 保持 OPEN，20 秒发送 ping，期间收到业务通知但无 pong，10 秒后关闭，900 ms 后新建连接 |
| WS-04 | 前端模拟 | 随机源固定 0.5，短连接连续断开，实际延迟依次 900、1800、3600、7200、14400、27000、27000 ms |
| WS-05 | 前端模拟 | 随机源两端对应首轮 800/1000 ms，封顶后 24000/30000 ms |
| WS-06 | 前端模拟 | 短连接不重置，成功心跳后再次断开按首轮 900 ms 重试 |
| WS-07 | 模拟＋集群 | 真实掉线期间发送 1 条，见 WS-11。模拟 onopen 无通知也能启动同步 |
| WS-08 | 前端模拟 | 初始 21，依次请求 after=21、121、221，补 203 条到 224，逐条比对。未在实库批量写入 203 条 |
| WS-09 | 前端模拟 | 打开、通知、手动同步同时触发，首请求只有一个。失败后游标仍是 2，乱序重叠页合并为 1–4 |
| WS-10 | 双节点实测 | app1 写入，app2 先收到 messages_changed 再显示正文。反向同样通过。日志 cross 1 ok / cross 2 ok |
| WS-11 | 实测 | 停止 m1ws523-app1-1，关闭后 15 ms 经 app2 写入，此时 101 数量仍为 1。新握手 101，上游 192.168.160.5:8080, 192.168.160.4:8080，最后一跳为 app2。关闭后 4029 ms 页面确认恢复，唯一正文计数为 1 |
| WS-12 | 前端模拟＋代码检查 | stop 后旧请求返回、旧 close、online 和推进 60 秒均未新增请求或连接。切班由 room.id 更换组件，未另做真机多班操作 |
| WS-13 | 前端模拟 | 握手卡住仍在 15 秒时通过 HTTP 取得第二条消息 |
| WS-14 | 实测＋单测 | 已认证 POST 成功，before=3 返回序号 [1,2]，匿名读取 403。模拟权限收回关闭 1008，前端 HTTP 403 后停止重试 |

### 5.3 复测与边界

1. 用全新项目名和独立数据库启动两个挂载相同 WAR 的 Tomcat，服务别名 app1、app2，共用 Nginx 原配置。确认两个 /auth/status 可用。仅用测试账号完成 /auth/bootstrap、/auth/login、/classes，账号须有该班级权限。
2. 同一浏览器分别打开两个直连地址及代理地址的 /chat。查看开发者工具 Network → WS，记录 101、代理上游、messages_changed 和一个完整心跳。分别在两个节点发送不同正文，在对端核对通知帧与页面内容，避免把定时轮询误认为实时广播。
3. 在隔离集群核对上游 IP 后，仅停止代理连接所属测试容器。观察关闭，立即经存活节点发送唯一正文。确认新握手上游最后一跳、after 参数和页面唯一消息。验证完销毁该临时项目。不要对日常数据库或共享节点执行故障模拟。
4. 实际网络中浏览器后台限速会影响计时。若代理单独拒绝升级且 HTTP 正常，浏览器只给出 1006 时仍会限速重试。JWT 合入后需复核握手和会话过期。未改变认证、代理、业务表及部署交付方式。

## 6. 个人学习索引

- 先读 ClassChat.tsx 的 Conversation、send 和 loadOlder，区分 POST 写入、WS 提醒和 HTTP 查正文。再读 chat-reliability.ts，按 connect → retry → sync → stop 跟踪状态。最后读 ClassChatSocketConfig.java 的握手、心跳、推送权限检查。
- 必须掌握的例子是游标 21 时断开，其他人发 22–24，onopen 主动 GET …/messages?after=21，返回三条，游标到 24。此时若再收到通知，尾随请求从 24 开始。请求失败时保留 21。历史页只改变展示列表。
- 常见追问包括为何不能只看 OPEN（半开连接仍可能显示 OPEN），为何不在 onopen 重置（短连反复触发），为何可以用 sequence 去重（表主键为 class_id 与 sequence，组件按班隔离），为何重连不依赖通知重放（正文持久化，可按序号补查）。
- 辅助阅读以 ClassChatMapper 的分页 SQL、B19 的触发器、AnalyticsNotifier.dispatch 和 nginx.conf 的 Upgrade 转发为主。无需修改这些文件。
- 现场展示建议依次看握手和心跳、跨节点发消息、停一个隔离节点并在断线期写入、确认补回一次。用 node --test tests/chat-reliability.test.mjs 在 web 下展示退避、迟到回调和 203 条分页补偿。

## 7. 团队版本兼容性复核

个人集成分支 feature/aria-m1-m6 基于团队 ca16711 合并 bb5ef88。原报告 1–6 节为 M1 首次验收快照。唯一冲突为 ClassChat.tsx 导入，保留 useSearchParams 和 startChat，班级选择仍按手动选择、URL 的 class、首班顺序。教学时从新版 Conversation 进入 startChat，前者行号较原表下移 5 行。

团队 SessionAuthenticationFilter 从 activity_session 取 JWT，AuthService.findByRawToken 校验签名、有效期及数据库会话摘要。握手使用同一 Authentication 和 canEnter。两个节点使用同一临时 KEY_DIRECTORY 卷。未更改团队认证算法。web 中 npm ci、npm test 28 通过，npm run build 成功。mvn -B clean package 296 项中 287 通过，9 个可选环境测试跳过。独立 ariam2qa 双 Tomcat + PostgreSQL 16，Chrome 从 39280、39281、39282 打开 /chat?class=测试班ID，三路 101，cross 1 ok、cross 2 ok、three heartbeats OK。禁用无关搜索和消息队列。后续复测脚本见 M2。
