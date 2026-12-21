# 从班委登录到保存联系电话

用两个独立浏览器窗口练习，一个普通窗口登录管理者，一个无痕窗口登录参与者。使用测试账号与虚构号码。请勿复制真实 Cookie、密钥或联系电话到截图中。

## 答辩时如何沿着代码讲

| 追问 | 建议打开的方法及观察点 |
| --- | --- |
| 两台服务器怎样共用限流次数？ | [SharedStore.limited](../src/main/java/com/activityassistant/service/SharedStore.java) 中的 ATTEMPT 脚本。观察首次设置过期时间和第六次拒绝的位置。 |
| JWT 没过期为什么退出后也不能用？ | [AuthService.findByRawToken](../src/main/java/com/activityassistant/service/AuthService.java) 先验证声明和签名，再按摘要查会话。退出后第二步查不到记录。 |
| 从哪里看到班级的数据权限？ | [WorkspaceAccess.classes](../src/main/java/com/activityassistant/security/WorkspaceAccess.java) 先筛选实际权限码，再看 ALL、MEMBER、CUSTOM 三个分支。 |
| 谁控制侧栏，谁控制按钮？ | [Layout](../web/src/components/Layout.tsx) 遍历 menus，[Workspace](../web/src/features/account/Workspace.tsx) 按组织过滤页签与按钮。服务端另做权限检查。 |
| 修改字典时为什么返回 409？ | [WorkspaceService.editEntry](../src/main/java/com/activityassistant/service/WorkspaceService.java) 的 WHERE 包含版本，影响行数为零时要求刷新。 |
| 审计为什么能记录业务失败？ | [WorkspaceAspect.audit](../src/main/java/com/activityassistant/security/WorkspaceAspect.java) 在事务外捕获运行时异常，主事务回滚后尝试记录失败。 |
| 电话在何时变成数据库密文？ | [ContactService.save](../src/main/java/com/activityassistant/service/ContactService.java) 中的 seal。传入账号上下文，绑定密文用途。 |
| 注解在哪里真正执行？ | [WorkspaceAspect.decrypt](../src/main/java/com/activityassistant/security/WorkspaceAspect.java) 获取规则，解密并校验，使用替换后的参数继续调用。 |

数据库部分见 [工作台 SQL 逐块中文注释](WORKSPACE_SQL_NOTES.md)。源码中遇到三引号包裹的 SQL 或 Lua 时，先读紧邻代码块上方的注释，避免在实际执行的字符串里混入解说。

## 先建立一条可以跟踪的业务流程

准备两个测试班级，让参与者只加入一班，保持参与者窗口打开。管理者进入「班级管理 → 管理角色」，创建自定义角色「班委」，勾选「查看班级活动」和「新增活动状态」，管理范围选择「成员所在班级」。保存后在「成员权限」中把角色分配给这位参与者。观察参与者窗口自动出现「班级管理」入口。

在浏览器中按 F12，打开网络面板，过滤 `auth`。在 IDE 中按下面的文件链接和方法名打断点。如果只想观察页面和请求，无需启动调试器。部署和环境变量见 [配置说明](WORKSPACE_SECURITY.md)。

```text
账号与密码 → 登录限流 → 密码校验 → 签发 JWT → 写入会话摘要
浏览器带 Cookie → 验签和查会话 → Spring Security 设置当前账号
工作台加载 → 按组织查角色和菜单 → React 展示页面与按钮
读取活动 → 校验操作权限 → 计算可见班级 → 查缓存或数据库
修改字典 → 校验按钮权限和行版本 → 写字典、切换缓存版本、写成功审计 → 提交
```

## 1. Redis 如何减少重复查询

读 [SharedStore.java](../src/main/java/com/activityassistant/service/SharedStore.java) 的 `limited` 和 `rows`。

**限流**。用户名和请求来源组合后计算摘要，得到计数键。Lua 在一次执行中递增计数，并在第一次设置 300 秒有效期。两个节点访问同一个键，验证密码前就占用次数，成功后清零。启用 Redis 但限流服务断开时，密码登录返回 503。关闭 Redis 才使用本地计数。

**查询**。进入 [WorkspaceService.activities](../src/main/java/com/activityassistant/service/WorkspaceService.java)，关注 `ids`、`key`。活动列表缓存键包含组织、活动版本、字典版本、可见班级集合摘要。两个权限范围不同的成员即使属于同一组织，也不会直接共用不同范围的结果。命中缓存仍需查询权限和版本。

| 问题 | 实现 | 自己验证 |
| --- | --- | --- |
| 反复查询空结果 | 有权查询但结果为空时缓存 15 秒 | 使用没有字典项的组织 |
| 热点键同时过期 | SET NX 申请三秒短锁，Lua 比较持有者再发布与释放 | 在 SharedStoreRedisTest 中查看 loads 计数 |
| 大量键同时过期 | 活动 60 秒、字典 600 秒，各增加 0 到 29 秒随机时间 | 查看不同键的 TTL |
| 改完仍读旧数据 | [V27 触发器](../src/main/resources/db/migration/V27__workspace_versions.sql) 在同一事务更新组织版本 | 修改字典后刷新活动，观察新键 |

在单机 Compose 环境，连续两次进入「各班活动」，分别运行以下命令。用扫描结果替换第三行的 KEY。集群模式在 compose 后加 `-f compose.cluster.yml`。

```powershell
docker compose exec redis redis-cli --scan --pattern 'aa:v2:*'
docker compose exec redis redis-cli info stats
docker compose exec redis redis-cli ttl 'KEY'
```

`keyspace_hits` 是实例累计值，后台请求也会影响它。精确验证时在 `rows` 的 `loader.get()` 设置断点。第一次无缓存应查业务表，第二次应直接反序列化。旧键可保留到 TTL 到期，内存压力也可能使其提前被淘汰。缓存异常时有界等待后回源，慢查询仍可能出现并行查库。

## 2. JWT 怎样识别登录账号

顺着 [AuthService.login](../src/main/java/com/activityassistant/service/AuthService.java) → [SessionJwt.issue](../src/main/java/com/activityassistant/security/SessionJwt.java) → [AuthController.sessionCookie](../src/main/java/com/activityassistant/controller/AuthController.java) 阅读。

- 登录成功后，`sub` 为账号 ID，`iss` 为签发者，`iat` 和 `exp` 是签发与过期时间，`jti` 让同一账号多次登录得到不同令牌。HS256 签名用于校验内容。载荷中不放密码和手机号。
- 浏览器保存 HttpOnly、SameSite=Strict 的 Cookie。数据库 `auth_sessions` 保存 JWT 的 SHA-256 摘要。每次请求由 [SessionAuthenticationFilter](../src/main/java/com/activityassistant/security/SessionAuthenticationFilter.java) 调用 `findByRawToken`，先验签、校验时间和声明，再核对会话与账号。
- **为什么 JWT 还要查库？** 退出或密码重置后，服务端撤销对应会话，原令牌随即失效。班级操作的授权由数据库实时判断，修改角色时保留会话。

练习时用同一参与者账号同时登录电脑和手机。管理者撤销这位成员的唯一角色。两端的「班级管理」入口会自动消失，个人首页仍可使用。查看 `/auth/status` 可以确认账号仍然在线。未登录访问受保护接口会返回 403 和 `authentication_required`，登录后无权执行某项操作也会返回 403，但不会要求重新登录。继续下面的练习前，给这位成员重新分配班委角色。

## 3. RBAC 如何判断谁能看哪个班级

打开 [V26 迁移](../src/main/resources/db/migration/V26__organization_rbac.sql) 中的 `workspace_access` 视图。先读关联关系，再看 [WorkspaceAccess.java](../src/main/java/com/activityassistant/security/WorkspaceAccess.java)。

```text
组织成员 → workspace_grants → workspace_roles → workspace_role_menu → workspace_menu
                                     ↓
                            workspace_role_class（指定班级）
```

`@PreAuthorize` 中的 `hasPermi` 先验证该组织内的操作权限。随后 `classes` 只取授予这项操作的角色，把这些角色的可见班级合并。组织管理员可以配置角色，普通角色无法获得角色管理权限。

**动手题**。再创建一个“统计员”，仅勾选「查看班级人数」，选择本组织全部班级，与班委一起赋给同一人。预期能查看两个班的人数，但活动列表仅有一班。若把两个角色的班级范围先合并再判断操作，二班活动就可能错误地显示出来。

## 4. 动态菜单和按钮为什么会变化

在网络面板查看 `GET /auth/workspace`。返回的 `menus` 决定侧栏，`scopes` 按组织提供 `role_keys`、`permissions` 和 `pages`。数据库中 M 是目录，C 是页面，F 是按钮操作。

- [Layout.tsx](../web/src/components/Layout.tsx) 加载导航，把结果传给路由子页面。
- [Workspace.tsx](../web/src/features/account/Workspace.tsx) 检查当前组织的可见页面和按钮权限，按需加载数据。
- [RoleManagement.tsx](../web/src/features/account/RoleManagement.tsx) 展示可委派的权限树。选择新增字典项会自动勾选查看权限。服务端也补齐这个依赖。
- [AnalyticsNotifier](../src/main/java/com/activityassistant/service/AnalyticsNotifier.java) 监听 PostgreSQL 提交后的通知，[NotificationStreamService](../src/main/java/com/activityassistant/service/NotificationStreamService.java) 向受影响账号的在线设备发送 `workspace` 事件。页面重新读取可用菜单和班级范围。即使只修改指定班级，原班级的数据也应从页面移除。
- [auth.tsx](../web/src/lib/auth.tsx) 负责检查登录状态。服务端对每个工作台请求校验当前权限。

练习时检查「活动状态」页签。仅授予新增权限时，[字典页](../web/src/features/account/Dictionary.tsx) 提供查询与新增，隐藏编辑和删除按钮。自动化脚本还会直接调用 PUT 和 DELETE，检查服务端是否返回 403。原有管理者任务发布和日志中心仍按原有规则控制。

## 5. 字典为什么需要两种版本

活动查询保留 `status` 用于业务判断，并通过 `status_label` 返回活动所属组织启用的名称。[activityStatusLabel](../web/src/lib/activity-view.ts) 优先采用中文配置，否则使用内置中文名称。例如 `queued` 默认显示“待发布”。这套规则覆盖列表、详情、发现、签到与反馈、组织活动、统计和历史复盘。

| 版本 | 解决的问题 |
| --- | --- |
| 字典项的 version | 防止两个管理员覆盖同一条记录。修改和删除时 SQL 同时匹配组织、状态码和版本 |
| 组织缓存版本 | 防止数据库提交后读取旧列表。修改一条字典项会改变这个组织的字典和活动查询使用的键 |

通过字典接口用同一版本先后提交两次修改，第二次应得到 409。用 GET 获取最新值后再决定怎样修改。删除再创建相同状态码也会生成新版本。

## 6. AOP 怎样自动记录操作

在 [WorkspaceController](../src/main/java/com/activityassistant/controller/WorkspaceController.java) 找到 `@Audited`，再到 [WorkspaceAspect.audit](../src/main/java/com/activityassistant/security/WorkspaceAspect.java) 找 `call.proceed()`。它表示继续执行被拦截的方法。

成功时，业务写入与审计写入共同提交。失败时先回滚，再尝试写一条失败审计。只记录动作、账号、组织、结果等受控字段。请求体和密码不会被这个切面序列化。请求在认证或参数绑定阶段被拦截时尚未进入切面。

重复第 5 步，打开“设置 → 操作审计”，找 `workspace.dictionary.edit` 的成功与失败。接口请求日志与业务审计用途不同，不要把两者相加当作修改次数。

## 7. 密码、手机号和密钥怎样分别处理

| 对象 | 代码和用途 |
| --- | --- |
| 登录密码 | [PasswordHasher](../src/main/java/com/activityassistant/security/PasswordHasher.java) 加随机盐派生 PBKDF2 摘要，登录时重新计算并比较 |
| 电话表单 | [PrivateContact.tsx](../web/src/features/account/PrivateContact.tsx) 用公钥执行 RSA-OAEP SHA-256。生产仍需 HTTPS |
| 数据库电话 | [ContactService](../src/main/java/com/activityassistant/service/ContactService.java) 用 AES-GCM 加密，关联账号 ID，读取时只返回脱敏值 |
| 密钥 | [SecurityKeys](../src/main/java/com/activityassistant/service/SecurityKeys.java) 分离 JWT 签名密钥与数据密钥，RSA 私钥以加密形式在节点间共享 |

在“设置 → 账号”保存虚构号码，在网络面板只核对请求字段 `encrypted` 和 `version`。下次读取应只显示前三位和后四位。此处加密范围为紧急联系电话，不包含既有短信登录标识、学号等其他字段。

## 8. 自定义注解如何先解密再校验

在 [DecryptValidated](../src/main/java/com/activityassistant/security/DecryptValidated.java) 看注解定义，再跟进 `WorkspaceAspect.decrypt`。运行时切面取得账号、版本和密文，使用服务端重新构造的 OAEP 标签解密。解密成功才按注解中的手机号表达式校验。通过后替换参数，再调用 `ContactService.save`。这个注解目前约定方法参数为账号、版本、密文，使用 Spring 代理从其他 Bean 调用才能触发。

| 输入 | 预期 |
| --- | --- |
| 正常号码与当前版本 | 保存成功，版本递增 |
| 损坏的密文或其他账号的密文 | 解密失败，400 |
| 正确加密的 123 | 解密成功，格式校验失败，400 |
| 已成功保存的同一请求再次提交 | 版本冲突，409 |
| 只把旧密文的版本号改成新版本 | OAEP 标签不匹配，400 |

## 自测入口

- [双节点验证脚本](../scripts/qa/verify_workspace.py) 覆盖跨节点推送、授权和撤权后保持登录、字典冲突、权限拒绝、重置密码、加密表单、登录限流和审计。只在隔离环境执行，脚本会创建测试账号和业务记录。
- [Redis 测试](../src/test/java/com/activityassistant/service/SharedStoreRedisTest.java) 检查并发回填、短锁、TTL 和旧持有者。需要本机测试 Redis 端口。
- [数据库测试](../src/test/java/com/activityassistant/service/WorkspaceAccessDatabaseTest.java) 检查多角色数据范围和缓存版本回滚。需要已迁移到 V27 的测试库。

```powershell
# 端口按自己的隔离测试环境替换
python scripts/qa/verify_workspace.py 18081 18082
mvn test "-Dworkspace.redis.port=59439" "-Dworkspace.test.jdbc=jdbc:postgresql://127.0.0.1:59438/activity" "-Dtest=WorkspaceAccessDatabaseTest,SharedStoreRedisTest,WorkspaceSecurityTest"
```

延伸阅读可对照 [若依权限方法](https://doc.ruoyi.vip/ruoyi-vue/document/htsc.html)、[JWT 验证实践](https://www.rfc-editor.org/rfc/rfc8725.html)、[Redis 锁的持有者校验](https://redis.io/docs/latest/develop/clients/patterns/distributed-locks/) 和 [Web Crypto RSA-OAEP 参数](https://developer.mozilla.org/en-US/docs/Web/API/RsaOaepParams)。
