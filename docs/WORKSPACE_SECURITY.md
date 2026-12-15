# 权限与安全配置

## 页面与权限边界

1. 管理者先在“班级管理”添加参与者，再进入“权限与字典”。角色只在当前组织内有效。一个成员在一个组织中可分配一个附加角色，原有参与者功能保留。
2. 创建“班委”，勾选“查看组织活动”，保存后在“成员授权”选择角色。角色编辑、分配、撤销或删除会清除受影响账号所有设备的会话。成员在下次受保护请求时需要重新登录。
3. 班委登录后可从“班委工作台”查看组织最近 100 条活动的标题、状态和创建日期。管理者可在活动状态字典中把 queued 显示为“排队中”。停用或删除后恢复原始状态码。字典只影响该工作台的组织活动列表。
4. “设置 → 账号 → 紧急联系电话”保存本人手机号，仅显示前三位和后四位。该号码与短信登录相互独立，注销账号后清除。浏览器需要 HTTPS 或 localhost 回环环境才能使用 Web Crypto。
5. “设置 → 操作审计”显示本组织的角色和字典变更。@Audited 在控制器外层记录方法执行结果，不保存请求体。未通过请求解析、认证或参数绑定的请求没有进入切面。私人联系方式及非本组织的失败请求不归入组织审计列表。

| 权限码 | 作用 |
| --- | --- |
| role.manage | 组织管理者专有，不能授予自定义角色 |
| activity.read | 只读组织活动摘要，不授予发布、编辑、报名名单或管理者接口权限 |
| dictionary.read | 查看状态码、名称和启用状态 |
| dictionary.write | 包含查看权限，允许保存、停用及删除字典项 |

登录后 GET /auth/workspace 返回基础角色、菜单及各组织的角色和权限。管理接口为 /auth/workspace/{org}/roles、/grant、/activities、/dictionary，均使用相同的组织路径前缀。每次请求都从数据库校验授权。原有管理者和参与者业务继续按原有角色与数据归属规则校验。

## 启动、密钥和恢复

- 常规启动使用 docker compose up -d --build，双节点使用 docker compose -f compose.cluster.yml up -d --build。Flyway 自动执行 V22。旧的随机 Cookie 无法通过 JWT 验签，升级后请重新登录。
- 单机、集群和生产 Compose 默认开启 Redis，API 首次启动在独立卷 activity_keys 中生成 data.key 和 jwt.key。两个节点共用同一卷。只允许 API 访问这个卷。生产环境可通过独立秘密管理系统向 API 注入 DATA_KEY 和 JWT_SECRET，每个都是独立的 32 字节随机值，采用标准 Base64 编码。避免将真实密钥写入仓库或共享给无关容器。
- **数据库备份不包含密钥卷。** 请单独加密备份密钥并限制访问，恢复旧数据库时一并恢复原密钥。更换 JWT_SECRET 会让已有 JWT 失效。丢失或直接替换 DATA_KEY 会导致已保存的电话及表单私钥无法解密。不要直接删除活动卷或使用 down -v 清理生产部署。
- 本地直接启动 Java 时，建议设置 KEY_DIRECTORY 指向仅运行账号可访问的持久化目录，文件系统须支持硬链接。也可直接提供上述两个环境变量。未配置时 JWT 使用进程随机密钥，重启会使会话失效，紧急联系电话功能关闭。独立运行默认关闭 Redis，使用进程内登录计数和数据库查询。要启用共享模式，设置 REDIS_ENABLED=true、REDIS_HOST 和 REDIS_PORT。
- JWT 使用 HS256、随机 jti 和 SESSION_DAYS 有效期，沿用 HttpOnly Cookie 与服务端会话摘要检查。退出、修改密码、重置密码和撤权删除对应会话。生产站点配置 HTTPS、COOKIE_SECURE=true 和正确的 PUBLIC_BASE_URL。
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

Redis 只在 Compose 内网提供服务。登录计数按来源地址和用户名的摘要共享，5 分钟内连续失败 5 次后拒绝下一次尝试，成功后清零。启用 Redis 后若无法执行限流，新密码登录会返回 503。缓存读写失败时业务查询回源数据库。

字典缓存 600 秒、活动摘要缓存 60 秒，额外随机增加 0 至 29 秒。空列表缓存 15 秒。并发回填使用两秒短锁，等待约 100 毫秒后可回源。PostgreSQL 触发器在源数据事务内更新版本，提交后旧键不再命中，回滚不改变版本。当前同类数据共用一个版本，任一组织更新会使其他组织的同类缓存也需重建。每次查询仍需校验权限和读取版本。TTL 到期后键失效，内存达到上限时 volatile-lfu 还可能提前淘汰带过期时间的键。

```sh
docker compose exec redis redis-cli --scan --pattern 'aa:*'
docker compose exec redis redis-cli info stats
# 将 KEY 替换为扫描到的完整键名
docker compose exec redis redis-cli ttl KEY
```

双节点验证脚本依赖 Python requests 和 cryptography。在**一次性测试环境**执行 python scripts/qa/verify_workspace.py 18081 18082。脚本会初始化空库或注册测试组织，添加成员和字典，验证跨节点 JWT、撤权、越权拒绝、密文损坏、解密后非法号码、正常保存、限流及退出。脚本保留测试数据，请勿对业务库执行。
