# 权限与安全配置

第一次阅读建议从 [八项功能动手教程](SECURITY_WALKTHROUGH.md) 开始。

## 教务岗位模板

模板用于预填新角色，保存后还需分配给本组织参与者。管理员可调整权限与范围。成员授权页按操作预览多个角色的合并结果。

| 岗位 | 默认权限 | 默认数据范围 |
| --- | --- | --- |
| 班委 | 查看班级活动、协助签到、发布班级通知 | 成员所在班级 |
| 班主任 | 全部 11 项班级操作 | 指定班级，可多选 |
| 教务员 | 查看班级活动、人数和统计，管理成员、发布班级通知 | 本组织全部班级 |
| 活动状态管理员 | 查看、新增、修改和停用活动状态 | 本组织共享 |

## 配置班委角色

1. 管理者打开「班级管理 → 管理角色」，点击「班委」填入模板。按实际职责勾选操作，选择管理范围，保存角色。
2. 点击「去分配角色」，或打开「班级管理 → 成员权限」。选择成员，勾选班委，核对每项操作对应的班级后保存。
3. 该成员已登录的电脑和手机会自动显示「班级管理」，无需重新登录。要让成员兼管全组织的班级人数，可以再给他一个只勾选「查看班级人数」的角色，范围选「本组织全部班级」。此时活动列表仍仅显示他所在班级的活动。
4. 要收回某个成员的权限，在「成员权限」中取消勾选对应角色并保存。要暂停所有班委的权限，编辑班委角色并取消勾选「启用角色」。以后重新启用即可恢复。删除角色会同时解除成员关联。

## 权限何时生效

- 保存成功后，服务端立即按最新权限处理后续请求。修改管理范围、停用、启用、删除角色，以及为成员分配或撤销角色，都保留成员的登录会话。即使旧页面仍打开，后端也会拒绝已撤销的操作。
- 在线设备通过 `/notifications/stream` 收到 `workspace` 事件，随后从服务端重新获取可用功能和班级范围。事件仅提示更新，不携带权限明细。设备离线、浏览器休眠或手机在后台时，恢复网络或回到前台后补查。
- 只变更指定班级时，功能名称可能保持原样，实际可见的班级和数据会更新。所有附加角色都收回后，成员仍可使用个人首页、作业和签到等原有功能。

## 权限与数据范围

| 权限码 | 授权内容 |
| --- | --- |
| `system:role:list`、`system:role:add`、`system:role:edit`、`system:role:remove`、`system:role:auth` | 角色管理和成员授权，仅限当前组织管理者 |
| `school:activity:list` | 只读活动摘要，不能发布、编辑或读取报名名单 |
| `school:activity:publish`、`school:activity:edit` | 分别允许发布活动、修改已发布且未结束的活动 |
| `school:attendance:manage` | 仅在开放签到期间，为本班符合条件的成员登记签到 |
| `school:feedback:view` | 查看评分汇总和成员同意分享的文字，不显示提交人姓名 |
| `school:assignment:publish`、`school:assignment:review` | 分别允许布置作业、检查提交情况和下载作业附件 |
| `school:class:list` | 只读班级名称及成员数量，不返回个人资料 |
| `school:member:manage` | 查看班级名单、创建学生账号、管理邀请码 |
| `school:notice:publish` | 发布班级通知，包括布置作业时通知班级群 |
| `school:analytics:view` | 按班级查看汇总统计 |
| `system:dict:list` | 查看活动状态字典 |
| `system:dict:add`、`system:dict:edit`、`system:dict:remove` | 分别允许新增、编辑与停用、删除字典项 |

- `MEMBER` 随本人班级成员关系变化，是新角色的默认值。`CUSTOM` 只包含管理员选定的本组织班级。`ALL` 包含当前组织全部班级。多角色只在**同一权限码内**合并范围。缓存键包含组织、数据版本及授权班级集合摘要。
- `GET /auth/workspace` 返回侧栏菜单和按组织划分的角色标识、权限码、可见页面。工作台目录、页面、按钮由 `workspace_menu` 定义，前端只渲染已实现的页面。新增业务页面仍需补充 React 组件和服务端权限校验。原有全功能管理者页面继续按原有角色与归属规则校验。
- 接口前缀为 `/auth/workspace/{org}`。角色使用 `GET/POST /roles`、`DELETE /roles/{id}`。授权使用 `POST /grant`，提交 `account` 和完整的 `role_ids` 数组。班级与活动分别使用 `GET /classes` 和 `GET /activities`。字典新增使用 `POST /dictionary`，编辑使用 `PUT /dictionary`，删除使用 `DELETE /dictionary/{code}`。新增遇到已有状态码返回 409。
- `@PreAuthorize` 调用 `WorkspaceAccess.hasPermi`。数据库视图 `workspace_access` 关联有效成员、启用角色和菜单。即使直接请求接口，服务端也会校验组织与权限。`@Audited` 记录控制器执行结果，不保存请求体。请求解析、认证或参数绑定失败发生在切面之前。
- “设置 → 账号 → 紧急联系电话”独立于角色授权，仅本人可查看脱敏号码。该号码与短信登录相互独立，注销账号后清除。浏览器需要 HTTPS 或本机回环地址才能使用 Web Crypto。

## 工作台版本升级

更换到支持实时授权的版本时，请同步更新所有 API 节点和网页。旧节点仍会在修改授权时注销成员的会话。浏览器首次切换新版可刷新一次，之后的授权变更会自动同步。[V36 授权版本与设备同步](WORKSPACE_SQL_NOTES.md#v36-授权版本与设备同步) 说明了数据库通知和断线后核对权限所用的版本号。

本文按工作台分支原始脚本编号说明功能。合并后的实际版本顺序取决于已有迁移历史，见 [数据库升级顺序](DATABASE.md#合并后的升级顺序)。

V27 需要同时升级 API 和网页，并在新节点开始接收流量之前停用旧节点。旧节点无法识别新的缓存版本规则。保留原有 DATA_KEY 和 JWT_SECRET。旧版电话密文继续可读，升级后请刷新已打开的表单。

- 字典 GET 返回每条记录的 `version`。修改时在 PUT 的 JSON 中回传它，删除时传 `?version=对应的UUID`。记录已变更、已删除或缺少版本返回 409。发生冲突时通过 GET 重新读取最新版本。
- GET /auth/workspace/contact 现在返回 `key`、`label`、`version`、`masked` 和 `configured`。未启用加密时仅返回 configured=false。使用 UTF-8 编码的 label 作为 RSA-OAEP 的参数。POST 发送 `encrypted` 和数字 `version`。成功后版本递增，再次保存请重新读取表单。
- 已打开的工作台在回到前台、聚焦或重新联网时复查会话，可见页面也会定期复查。服务端仍逐请求检查登录及授权。过期会话后台每 10 分钟分批清理，每个节点单次最多清理 2000 条。清理前已过期的令牌也无法使用。

### 从 V25 升级时的角色迁移

Flyway 自动执行 V26。已有角色与成员关联保留，旧角色生成 `role_原ID` 权限字符。原 `activity.read` 保留组织范围，`dictionary.read` 转为字典查看，`dictionary.write` 转为字典查看及三个操作权限。升级前备份数据库，两个节点同时升级，避免旧节点访问已迁移的权限列。外部调用方编辑字典时需改用 PUT。

## 启动、密钥和恢复

- 常规启动使用 docker compose up -d --build，双节点使用 docker compose -f compose.cluster.yml up -d --build。旧的随机 Cookie 无法通过 JWT 验签，升级后请重新登录。
- 单机、集群和生产 Compose 默认开启 Redis，API 首次启动在独立卷 activity_keys 中生成 data.key 和 jwt.key。两个节点共用同一卷。只允许 API 访问这个卷。生产环境可通过独立秘密管理系统向 API 注入 DATA_KEY 和 JWT_SECRET，每个都是独立的 32 字节随机值，采用标准 Base64 编码。避免将真实密钥写入仓库或共享给无关容器。
- **数据库备份不包含密钥卷。** 请单独加密备份密钥并限制访问，恢复旧数据库时一并恢复原密钥。更换 JWT_SECRET 会让已有 JWT 失效。丢失或直接替换 DATA_KEY 会导致已保存的电话及表单私钥无法解密。不要直接删除活动卷或使用 down -v 清理生产部署。
- 本地直接启动 Java 时，建议设置 KEY_DIRECTORY 指向仅运行账号可访问的持久化目录，文件系统须支持硬链接。也可直接提供上述两个环境变量。未配置时 JWT 使用进程随机密钥，重启会使会话失效，紧急联系电话功能关闭。独立运行默认关闭 Redis，使用进程内登录计数和数据库查询。要启用共享模式，设置 REDIS_ENABLED=true、REDIS_HOST 和 REDIS_PORT。
- JWT 使用 HS256、随机 jti 和 SESSION_DAYS 有效期，沿用 HttpOnly Cookie 与服务端会话摘要检查。退出登录会撤销当前会话，修改或重置密码会撤销该账号的全部会话。变更班级角色只更新授权。生产站点配置 HTTPS、COOKIE_SECURE=true 和正确的 PUBLIC_BASE_URL。
- RSA-OAEP SHA-256 加密表单，@DecryptValidated 解密后检查手机号格式。AES-256-GCM 分别加密数据库内的号码和 RSA 私钥，号码关联账号 ID，密码仍使用单向哈希。JWT_SECRET 也支持 ENC(...) 格式，解密所用 DATA_KEY 须独立提供。

### 生成加密的 JWT_SECRET

在已配置 DATA_KEY 的安全终端中使用 Python 和 cryptography 执行以下代码。程序生成新的签名密钥，仅输出配置密文。将同一输出作为所有节点的 JWT_SECRET 值。

```python
import base64, os
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

key = base64.b64decode(os.environ["DATA_KEY"], validate=True)
assert len(key) == 32
iv = os.urandom(12)
secret = base64.b64encode(os.urandom(32))
sealed = AESGCM(key).encrypt(iv, secret, b"JWT_SECRET")
print("ENC(" + base64.b64encode(iv + sealed).decode() + ")")
```

## 缓存与验证

Redis 只在 Compose 内网提供服务。登录计数按来源地址和用户名的摘要共享，从首次尝试开始计时 5 分钟，在验证密码前原子预占次数，超过 5 次返回 429，成功后清零。单机关闭 Redis 时计数仅在本进程有效，最多保留 5 万个来源组合。启用 Redis 后若无法执行限流，新密码登录会返回 503。缓存读写失败时业务查询回源数据库。

字典缓存 600 秒、活动摘要缓存 60 秒，额外随机增加 0 至 29 秒。空列表缓存 15 秒。并发回填使用三秒短锁，未获得锁的请求最多等待约 200 毫秒再自行回源，仅锁的当前持有者可写入缓存。PostgreSQL 触发器在源数据事务内更新版本，提交后旧键不再命中，回滚不改变版本。V27 按组织及数据类型记录版本。字典变化还会切换该组织活动摘要的缓存键。每次查询仍需校验权限和读取版本。TTL 到期后键失效，内存达到上限时 volatile-lfu 还可能提前淘汰带过期时间的键。

```sh
docker compose exec redis redis-cli --scan --pattern 'aa:*'
docker compose exec redis redis-cli info stats
# 将 KEY 替换为扫描到的完整键名
docker compose exec redis redis-cli ttl KEY
```

数据库范围测试可通过 `mvn test -Dworkspace.test.jdbc=jdbc:postgresql://127.0.0.1:55432/activity -Dtest=WorkspaceAccessDatabaseTest` 在已迁移的测试库执行，测试数据随事务回滚。

双节点验证脚本依赖 Python requests 和 cryptography。在**一次性测试环境**执行 python scripts/qa/verify_workspace.py 18081 18082。脚本会初始化空库或注册测试组织，添加成员和字典，验证节点一修改授权后节点二收到更新并沿用原会话、多角色叠加、变更指定班级、撤权、越权拒绝、字典冲突、密文损坏、解密后非法号码、重复提交、重置密码、审计、限流及退出。脚本保留测试数据，请勿对业务库执行。
