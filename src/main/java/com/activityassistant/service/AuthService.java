/**
 * 【项目源码注解】
 *
 * 代码层：业务服务层
 * 主要职责：实现权限、业务规则、事务和跨模块流程编排。
 * 本文件重点：AuthService
 * 阅读提示：从 public 方法开始，再追踪 mapper 和外部服务。
 */

package com.activityassistant.service;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.config.AppProperties;
import com.activityassistant.mapper.AuthMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.PasswordHasher;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import com.activityassistant.security.SessionJwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;


@Service
public class AuthService {
    // 浏览器 Cookie 的名称；数据库只保存JWT的摘要，不保存可直接使用的原令牌。
    public static final String SESSION_COOKIE = "activity_session";

    // 认证流程依赖：账号数据、密码处理、会话配置、审计记录、JWT 和共享限流。
    private final AuthMapper accounts;
    private final PasswordHasher passwords;
    private final AppProperties properties;
    private final AuditService audits;
    private LoginLogService loginLogs;
    // 直接构造服务的测试可使用临时签名器。Spring 启动后通过 configureSessions 换成统一的密钥组件。
    private SessionJwt jwt = new SessionJwt("");
    private SharedStore shared;

    // 将签名器和共享存储成对注入，保证同一服务签发与验证用的是同一套密钥。
    @org.springframework.beans.factory.annotation.Autowired
    void configureSessions(SecurityKeys keys, SharedStore store) {
        jwt = keys.jwt();
        shared = store;
    }
    private final LocalLoginWindow local = new LocalLoginWindow();

    // 未开启 Redis 时使用进程内的五分钟固定窗口。多节点若要共用次数，必须开启共享限流。
    static final class LocalLoginWindow {
        // 每个来源组合记录固定过期时刻和已占用次数。LinkedHashMap 按插入顺序排队，最老的窗口在前。
        private record Window(long expires, int count) {}
        private final LinkedHashMap<String,Window> attempts = new LinkedHashMap<>();

        // 同步保护清理、判断和计数这三个步骤，避免多个并发请求同时认为自己是第五次。
        synchronized boolean limited(String key, long now) {
            // 窗口长度相同且更新时不延长有效期，所以从头清除过期项，遇到第一个未过期项即可停止。
            while (!attempts.isEmpty() && attempts.firstEntry().getValue().expires() <= now)
                attempts.pollFirstEntry();
            Window current = attempts.get(key);
            // 新来源从第一次尝试开始计时。达到五万项先移除最早的窗口，限制本地内存占用。
            if (current == null) {
                if (attempts.size() >= 50_000) attempts.pollFirstEntry();
                attempts.put(key,new Window(now + 300_000,1));
            } else {
                // 已占满五次则拒绝，否则只增加次数，保留首次请求确定的截止时刻。
                if (current.count() >= 5) return true;
                attempts.put(key,new Window(current.expires(),current.count()+1));
            }
            return false;
        }

        // 登录成功后清掉对应窗口。与计数方法共用同一把对象锁。
        synchronized void clear(String key) {
            attempts.remove(key);
        }
    }

    // Spring 构造器注入：由容器提供这些服务，AuthController 不需要自己创建它们。
    public AuthService(AuthMapper accounts, PasswordHasher passwords, AppProperties properties, AuditService audits) {
        this.accounts = accounts;
        this.passwords = passwords;
        this.properties = properties;
        this.audits = audits;
    }

    // 登录日志组件是可选依赖。认证流程可独立测试，注入后才额外记录登录结果。
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void loginLogs(LoginLogService service) {
        loginLogs = service;
    }

    // 判断系统是否已经存在账号，用于区分首次初始化页面和正常登录页面。
    public boolean initialized() {
        return accounts.findAnyAccount().isPresent();
    }

    // 验证 JWT 的签名和有效期后，用摘要查找未撤销的会话，核对账号。
    public Optional<AccountPrincipal> findByRawToken(String token) {
        // 缺少 Cookie 时不查库。验签失败返回空 Optional，flatMap 后的数据库查询也不会运行。
        if (token == null || token.isBlank()) return Optional.empty();
        // SHA-256 用于按令牌摘要定位会话。再核对 sub 和账号 ID，防止只凭签名或只凭会话记录建立身份。
        return jwt.subject(token).flatMap(id -> accounts.findSession(sha256(token), LocalDateTime.now().toString())
                .map(this::principal).filter(account -> id.equals(account.id())));
    }

    // 首次初始化：创建第一位管理者、组织、安全设置和隐私同意记录，并立即登录。
    @Transactional
    public LoginResult bootstrap(ApiModels.BootstrapRequest body) {
        // 隐私同意和首次初始化条件必须同时满足。普通注册由下方 register 处理。
        if (!body.acceptPrivacy()) throw ApiException.badRequest("必须阅读并同意隐私政策与用户协议");
        if (initialized()) throw ApiException.forbidden("系统已经完成初始化");
        String now = LocalDateTime.now().toString();
        // 新账号和安全设置属于同一事务，后续任意一步失败都会撤销本次初始化写入。
        String accountId = createAccount(body.username(), body.displayName(), body.password(), "manager", "");
        if (body.appearanceIndex() != null) saveAppearance(accountId, body.appearanceIndex(), 0);
        accounts.initializeSecurity(accountId, now);
        // 创建独立组织并赋予所有者身份。账号基础角色和组织成员关系分别存储。
        String organizationId = Ids.shortId();
        accounts.createOrganization(organizationId, body.organizationName(), accountId, now);
        accounts.grantOwner(organizationId, accountId, now);
        accounts.recordConsent(accountId, now);
        audits.write("account.bootstrap", accountId, organizationId, "account", accountId, Map.of("username", body.username()));
        // 签发令牌后重新读取账号，构建只含可公开字段的主体交给控制器。
        String token = createSession(accountId);
        AccountPrincipal principal = accounts.findNewAccount(accountId)
                .map(this::principal).orElseThrow();
        return new LoginResult(principal, token);
    }

    // 普通注册：检查角色、用户名和隐私协议，再创建账号及对应组织关系。
    @Transactional
    public LoginResult register(ApiModels.RegisterRequest body) {
        // 注册只接受两种基础角色。班委等附加角色应通过成员授权分配。
        if (!body.acceptPrivacy()) throw ApiException.badRequest("必须阅读并同意隐私政策与用户协议");
        if (!List.of("manager", "participant").contains(body.role())) throw ApiException.badRequest("请选择管理者或参与者");
        if (!initialized()) throw ApiException.badRequest("请先完成首位管理者初始化");
        if (accounts.findUsername(body.username()).isPresent())
            throw ApiException.badRequest("用户名已被使用，请换一个");
        String now = LocalDateTime.now().toString();
        String accountId;
        // 先查用户名只能提前提示。并发注册仍可能同时通过前置检查，所以还要处理数据库唯一约束异常。
        try {
            accountId = createAccount(body.username(), body.displayName(), body.password(), body.role(), "");
        } catch (org.springframework.dao.DuplicateKeyException exception) {
            throw ApiException.badRequest("用户名已被使用，请换一个");
        }
        if (body.appearanceIndex() != null) saveAppearance(accountId, body.appearanceIndex(), 0);
        accounts.initializeSecurity(accountId, now);
        String organizationId = null;
        // 注册为管理者时创建自己的组织，组织名称为空则由显示名生成。参与者的班级关系由后续导入建立。
        if ("manager".equals(body.role())) {
            organizationId = Ids.shortId();
            String name = body.organizationName() == null || body.organizationName().isBlank() ? body.displayName().trim() + "的组织" : body.organizationName().trim();
            accounts.createOrganization(organizationId, name, accountId, now);
            accounts.grantOwner(organizationId, accountId, now);
        }
        // 同意记录、注册审计和登录会话一并写入，响应不包含数据库中的密码摘要。
        accounts.recordConsent(accountId, now);
        audits.write("account.register", accountId, organizationId, "account", accountId, Map.of("role", body.role()));
        AccountPrincipal account = accounts.findNewAccount(accountId).map(this::principal).orElseThrow();
        return new LoginResult(account, createSession(accountId));
    }

    // 用户名密码登录：先限流，再查询账号、验证密码摘要并创建新会话。
    @Transactional
    public LoginResult login(ApiModels.LoginRequest body, String remoteAddress) {
        return login(body, remoteAddress, "");
    }

    // 浏览器入口还带上 User-Agent，便于区分登录设备。上面的重载在缺少该信息时传空字符串。
    @Transactional
    public LoginResult login(ApiModels.LoginRequest body, String remoteAddress, String userAgent) {
        // 第一步，用来源地址和用户名的摘要作为限流键。密码验证前预占次数，成功后清零。
        String key = sha256(remoteAddress + ":" + body.username());
        boolean distributed = shared != null && shared.enabled();
        // 只选择一种计数方式。超出限制时先记录 RATE_LIMITED 再返回 429，跳过耗时的密码派生。
        if (distributed ? shared.limited(key) : local.limited(key,System.currentTimeMillis())) {
            if (loginLogs != null) loginLogs.failure(null, null, body.username(), remoteAddress, userAgent, "RATE_LIMITED");
            throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "登录失败次数过多，请 5 分钟后再试");
        }

        // 2. 查询状态正常的账号；账号不存在和密码错误都返回同一个模糊提示。
        Map<String, Object> row = accounts.findLoginAccount(body.username()).orElse(null);
        if (row == null || !passwords.verify(body.password(), String.valueOf(row.get("password_hash")))) {
            // 失败日志能区分已知账号和未知账号。响应使用统一提示，避免通过错误文案判断用户名是否存在。
            if (loginLogs != null) {
                String accountId = row == null ? null : String.valueOf(row.get("id"));
                String organizationId = accountId == null ? null : organizationOf(accountId);
                loginLogs.failure(accountId, organizationId, body.username(), remoteAddress, userAgent,
                        "INVALID_CREDENTIALS");
            }
            throw new ApiException(org.springframework.http.HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }

        // 3. 成功后清除失败记录，创建会话并把不含密码摘要的账号主体返回 Controller。
        if (distributed) shared.clear(key);
        else local.clear(key);
        AccountPrincipal principal = principal(row);
        // 成功日志记录主体、组织、来源与客户端信息，令牌只在下一步创建。
        if (loginLogs != null) {
            loginLogs.success(principal.id(), organizationOf(principal.id()), principal.username(),
                    remoteAddress, userAgent);
        }
        return new LoginResult(principal, createSession(principal.id()));
    }

    // 创建账号的统一入口：生成账号编号、处理密码摘要并写入用户表。
    public String createAccount(String username, String displayName, String password, String role, String studentNo) {
        String id = Ids.accountId();
        // 原始密码仅传入 PasswordHasher。传给 MyBatis 的字段已经是包含盐和派生值的字符串。
        accounts.createAccount(id, username.trim(), displayName.trim(),
                studentNo == null ? "" : studentNo.trim(), passwords.hash(password), role, LocalDateTime.now().toString());
        return id;
    }

    // 创建会话：签发带随机 jti 的 JWT，数据库保存摘要、账号和过期时间。
    public String createSession(String accountId) {
        // JWT 的 exp 使用绝对时间。会话表沿用数据库现有的本地时间字符串，两个有效期都取自 sessionDays。
        String token = jwt.issue(accountId, java.time.Instant.now().plus(properties.sessionDays(), ChronoUnit.DAYS));
        LocalDateTime now = LocalDateTime.now();
        // 数据库只保留摘要。原始 JWT 仅交给控制器设置 Cookie，客户端后续自动携带。
        accounts.createSession(sha256(token), accountId, now.plusDays(properties.sessionDays()).toString(), now.toString());
        return token;
    }

    // 注销：根据浏览器原令牌计算摘要，并删除数据库中的对应会话。
    public void logout(String rawToken) {
        // 退出只删除与当前 Cookie 匹配的一条会话，其他设备仍可使用各自的令牌。
        if (rawToken != null && !rawToken.isBlank()) accounts.deleteSession(sha256(rawToken));
    }

    // 主动改密先验证旧密码并拒绝复用，成功后撤销该账号全部会话，包括当前设备。
    @Transactional
    public void changePassword(AccountPrincipal account, String currentPassword, String newPassword) {
        // 锁住账号记录后再检查旧密码，避免两个改密事务根据同一个旧值同时通过校验。
        String encoded = accounts.lockPassword(account.id()).orElseThrow();
        if (!passwords.verify(currentPassword, encoded)) throw ApiException.badRequest("当前密码错误");
        replacePassword(account.id(), encoded, newPassword, "account.password_change");
    }

    // 仅由已锁定账号并核实绑定验证码的找回流程调用，与验证码消费处于同一个事务。
    void recoverPassword(String accountId, String encoded, String newPassword) {
        replacePassword(accountId, encoded, newPassword, "account.password_recovery");
    }

    private void replacePassword(String accountId, String encoded, String newPassword, String action) {
        if (passwords.verify(newPassword, encoded)) throw ApiException.badRequest("新密码不能与当前密码相同");
        setPassword(accountId, newPassword, false);
        audits.write(action, accountId, organizationOf(accountId), "account", accountId, null);
    }

    // 写入新密码摘要并设置强制改密标记；重置密码后旧会话全部失效。
    @Transactional
    public void setPassword(String accountId, String password, boolean forceChange) {
        String now = LocalDateTime.now().toString();
        accounts.updatePassword(passwords.hash(password), accountId);
        // 先更新强制改密标记。旧账号没有安全设置行时，补建一条并记录本次密码更新时间。
        int updated = accounts.updateSecurity(forceChange ? 1 : 0, now, accountId);
        if (updated == 0) accounts.createSecurity(accountId, forceChange ? 1 : 0, now);
        // 按账号删除所有会话摘要，其他节点下一次核对会话时也会拒绝旧 JWT。
        accounts.deleteAccountSessions(accountId);
    }

    @Transactional
    public Map<String, Object> updateAppearance(AccountPrincipal account, ApiModels.AppearanceRequest body) {
        // 另一标签页可能已换号。客户端传来的账号只用于校验，实际写入始终取当前登录账号。
        if (!account.id().equals(body.accountId())) throw ApiException.forbidden("登录账号已切换，请刷新页面后再试");
        saveAppearance(account.id(), body.appearanceIndex(), body.appearanceVersion());
        return Map.of("id", account.id(), "appearance_index", body.appearanceIndex(),
                "appearance_version", body.appearanceVersion() + 1);
    }

    private void saveAppearance(String accountId, int index, long version) {
        if (accounts.updateAppearance(accountId, index, version) != 1) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "其他设备已修改装扮，请查看最新装扮后再试");
        }
    }

    // 把数据库行转换成接口可安全使用的账号主体，密码摘要不会被带出服务层。
    public AccountPrincipal principal(Map<String, Object> row) {
        return new AccountPrincipal(String.valueOf(row.get("id")), String.valueOf(row.get("username")),
                String.valueOf(row.get("display_name")), row.get("student_no") == null ? null : String.valueOf(row.get("student_no")),
                String.valueOf(row.get("role")), String.valueOf(row.get("status")), String.valueOf(row.get("created_at")),
                // 左连接查不到安全设置时按 0 处理，保持旧账号兼容。
                ((Number) row.getOrDefault("force_password_change", 0)).intValue(),
                row.get("appearance_index") instanceof Number index ? index.intValue() : null,
                ((Number) row.getOrDefault("appearance_version", 0L)).longValue());
    }

    // 查询账号所属组织；各种审计记录用它标记操作发生在哪个组织。
    public String organizationOf(String accountId) {
        // 这里取最早加入的组织作为传统审计上下文。多组织工作台的授权必须按请求中的目标组织另行判断。
        return accounts.findOrganization(accountId)
                .map(row -> String.valueOf(row.get("organization_id"))).orElse(null);
    }

    // 会话令牌入库前统一计算 SHA-256 摘要，避免数据库泄露后直接获得登录凭证。
    static String sha256(String value) {
        try {
            // UTF-8 确定输入字节，十六进制给出可稳定比较的摘要字符串。密码另用带盐的 PBKDF2。
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    // 登录结果在后端内部传递。控制器分别把账号写入 JSON、令牌写入 HttpOnly Cookie。
    public record LoginResult(AccountPrincipal account, String token) {}
}
