# M5 · Spring Security 核查与验收

## 教学调用链

以下 Java 路径相对 src/main/java/com/activityassistant。当前团队基线 ca16711 已包含 JWT 和组织权限。M5 新增验收脚本，业务认证代码保持原状。

1. **登录**　controller/AuthController.java 83–85 login → service/AuthService.java 158–187 login（账号、限流、passwords.verify）→ 199–204 createSession → security/SessionJwt.java 24–35 issue 签发含随机 jti 的 JWT。数据库存摘要，AuthController 158–170 withCookie / sessionCookie 写入 activity_session。
2. **普通请求**　config/SecurityConfig.java 33–71 securityFilterChain 配置 STATELESS 和路由规则。OriginValidationFilter 核查有会话的写请求来源。security/SessionAuthenticationFilter.java 40–57 doFilterInternal 读取 Cookie → AuthService 97–103 findByRawToken → SessionJwt.subject 37–55 验证令牌 → accounts.findSession 验证有效会话和账号 → UsernamePasswordAuthenticationToken 保存 AccountPrincipal、凭据和 ROLE_ 权限到 SecurityContextHolder。RequestLogFilter 排在会话过滤器之后。无服务器 HttpSession 仍允许数据库撤销。
3. **授权业务**　controller/ClassChatController.java 25–40 rooms/messages/send → AuthController.required 148–155 取已认证主体 → service/ClassChatService.java 22–59 按班级校验 → mapper/ClassChatMapper.java 的 canEnter 查成员关系或管理组织。前端隐藏菜单不能替代这一层。
4. **拒绝路径**　SecurityConfig 41–61 声明 /auth/status、登录、公开页面等白名单。/discovery/activities 要求 PARTICIPANT，其他未放行接口需 authenticated。空或无效身份访问受保护路径进入 authenticationEntryPoint 返回 403。错误密码由登录业务返回 401，初始密码限制由过滤器返回 403，跨班级由业务权限拒绝。
5. **握手**　config/ClassChatSocketConfig.java 43–68 registerWebSocketHandlers 注册 beforeHandshake，检查班级格式、Authentication、凭据与 canEnter。86–105 建连及回 pong，120–141 notifyClient 推送前复核会话及权限。心跳不授予数据访问权。断线后代理重选节点，新节点使用共享密钥与库重新认证。
6. **职责**　service/SecurityKeys 读取共享 KEY_DIRECTORY。JWT 负责令牌身份声明，Spring Security 负责当前请求主体与准入。security/WorkspaceAccess.java 15–36 hasPermi、classes 查询 workspace_access 的组织权限和 ALL/MEMBER/CUSTOM 范围。群聊仍使用自身 canEnter。与队友的接口边界保持一致。

## 可复现测试

沿用 M2 隔离双节点环境和测试管理员。在仓库根执行 node scripts/qa/security-check.mjs，再执行 node scripts/qa/cluster-chat.cjs --fault。前者需要 Node 24，QA_PASS 与初始化时相同，每轮新建独立参与者，仅限测试库。后者需要 Playwright 与 Chrome。以下结果来自真实 HTTP 和升级请求。

| 编号 | 预期与输入 | 实测 |
|---|---|---|
| SEC-01、02 | 正确口令放行、随机错误口令拒绝 | 200、401 |
| SEC-03、04 | 匿名和已登录分别访问班级列表 | 403、200 |
| SEC-05 | 管理员访问仅参与者接口 | 403 |
| SEC-06 | 无效 Cookie、退出后复用已撤销会话 | 均 403。未等待自然过期 |
| SEC-07、08 | 合法与匿名握手 | 101、403 |
| SEC-09 | 非本班参与者读取记录、握手 | 均 403 |
| SEC-10 | 双向广播、心跳、故障重连和补偿 | 三路 101，cross 1/2 ok，three heartbeats OK，failover and gap OK 1 2 |

另在随机回环端口启动普通 HTTP 200 服务，Node WebSocket 客户端触发 error，输出 HTTP 200 rejected。演示按 200 登录 → 101 → 退出 → 原 Cookie 403 顺序讲解，不展示令牌。测试不涵盖所有动态角色组合。
