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
    private SessionJwt jwt = new SessionJwt("");
    private SharedStore shared;

    @org.springframework.beans.factory.annotation.Autowired
    void configureSessions(SecurityKeys keys, SharedStore store) {
        jwt = keys.jwt();
        shared = store;
    }
    private final LocalLoginWindow local = new LocalLoginWindow();

    // Single-node fallback uses the same five-minute fixed window as Redis.
    static final class LocalLoginWindow {
        private record Window(long expires, int count) {}
        private final LinkedHashMap<String,Window> attempts = new LinkedHashMap<>();

        synchronized boolean limited(String key, long now) {
            while (!attempts.isEmpty() && attempts.firstEntry().getValue().expires() <= now)
                attempts.pollFirstEntry();
            Window current = attempts.get(key);
            if (current == null) {
                if (attempts.size() >= 50_000) attempts.pollFirstEntry();
                attempts.put(key,new Window(now + 300_000,1));
            } else {
                if (current.count() >= 5) return true;
                attempts.put(key,new Window(current.expires(),current.count()+1));
            }
            return false;
        }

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
        if (token == null || token.isBlank()) return Optional.empty();
        return jwt.subject(token).flatMap(id -> accounts.findSession(sha256(token), LocalDateTime.now().toString())
                .map(this::principal).filter(account -> id.equals(account.id())));
    }

    // 首次初始化：创建第一位管理者、组织、安全设置和隐私同意记录，并立即登录。
    @Transactional
    public LoginResult bootstrap(ApiModels.BootstrapRequest body) {
        if (!body.acceptPrivacy()) throw ApiException.badRequest("必须阅读并同意隐私政策与用户协议");
        if (initialized()) throw ApiException.forbidden("系统已经完成初始化");
        String now = LocalDateTime.now().toString();
        String accountId = createAccount(body.username(), body.displayName(), body.password(), "manager", "");
        accounts.initializeSecurity(accountId, now);
        String organizationId = Ids.shortId();
        accounts.createOrganization(organizationId, body.organizationName(), accountId, now);
        accounts.grantOwner(organizationId, accountId, now);
        accounts.recordConsent(accountId, now);
        audits.write("account.bootstrap", accountId, organizationId, "account", accountId, Map.of("username", body.username()));
        String token = createSession(accountId);
        AccountPrincipal principal = accounts.findNewAccount(accountId)
                .map(this::principal).orElseThrow();
        return new LoginResult(principal, token);
    }

    // 普通注册：检查角色、用户名和隐私协议，再创建账号及对应组织关系。
    @Transactional
    public LoginResult register(ApiModels.RegisterRequest body) {
        if (!body.acceptPrivacy()) throw ApiException.badRequest("必须阅读并同意隐私政策与用户协议");
        if (!List.of("manager", "participant").contains(body.role())) throw ApiException.badRequest("请选择管理者或参与者");
        if (!initialized()) throw ApiException.badRequest("请先完成首位管理者初始化");
        if (accounts.findUsername(body.username()).isPresent())
            throw ApiException.badRequest("用户名已被使用，请换一个");
        String now = LocalDateTime.now().toString();
        String accountId;
        try {
            accountId = createAccount(body.username(), body.displayName(), body.password(), body.role(), "");
        } catch (org.springframework.dao.DuplicateKeyException exception) {
            throw ApiException.badRequest("用户名已被使用，请换一个");
        }
        accounts.initializeSecurity(accountId, now);
        String organizationId = null;
        if ("manager".equals(body.role())) {
            organizationId = Ids.shortId();
            String name = body.organizationName() == null || body.organizationName().isBlank() ? body.displayName().trim() + "的组织" : body.organizationName().trim();
            accounts.createOrganization(organizationId, name, accountId, now);
            accounts.grantOwner(organizationId, accountId, now);
        }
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

    @Transactional
    public LoginResult login(ApiModels.LoginRequest body, String remoteAddress, String userAgent) {
        // 1. 统计同一来源和用户名最近 5 分钟的失败次数。
        String key = sha256(remoteAddress + ":" + body.username());
        boolean distributed = shared != null && shared.enabled();
        if (distributed ? shared.limited(key) : local.limited(key,System.currentTimeMillis())) {
            if (loginLogs != null) loginLogs.failure(null, null, body.username(), remoteAddress, userAgent, "RATE_LIMITED");
            throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "登录失败次数过多，请 5 分钟后再试");
        }

        // 2. 查询状态正常的账号；账号不存在和密码错误都返回同一个模糊提示。
        Map<String, Object> row = accounts.findLoginAccount(body.username()).orElse(null);
        if (row == null || !passwords.verify(body.password(), String.valueOf(row.get("password_hash")))) {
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
        if (loginLogs != null) {
            loginLogs.success(principal.id(), organizationOf(principal.id()), principal.username(),
                    remoteAddress, userAgent);
        }
        return new LoginResult(principal, createSession(principal.id()));
    }

    // 创建账号的统一入口：生成账号编号、处理密码摘要并写入用户表。
    public String createAccount(String username, String displayName, String password, String role, String studentNo) {
        String id = Ids.accountId();
        accounts.createAccount(id, username.trim(), displayName.trim(),
                studentNo == null ? "" : studentNo.trim(), passwords.hash(password), role, LocalDateTime.now().toString());
        return id;
    }

    // 创建会话：签发带随机 jti 的 JWT，数据库保存摘要、账号和过期时间。
    public String createSession(String accountId) {
        String token = jwt.issue(accountId, java.time.Instant.now().plus(properties.sessionDays(), ChronoUnit.DAYS));
        LocalDateTime now = LocalDateTime.now();
        accounts.createSession(sha256(token), accountId, now.plusDays(properties.sessionDays()).toString(), now.toString());
        return token;
    }

    // 注销：根据浏览器原令牌计算摘要，并删除数据库中的对应会话。
    public void logout(String rawToken) {
        if (rawToken != null && !rawToken.isBlank()) accounts.deleteSession(sha256(rawToken));
    }

    // 修改密码：验证旧密码、禁止新旧密码相同，然后撤销其他登录会话。
    @Transactional
    public void changePassword(AccountPrincipal account, String currentPassword, String newPassword) {
        String encoded = accounts.lockPassword(account.id()).orElseThrow();
        if (!passwords.verify(currentPassword, encoded)) throw ApiException.badRequest("当前密码错误");
        if (passwords.verify(newPassword, encoded)) throw ApiException.badRequest("新密码不能与当前密码相同");
        setPassword(account.id(), newPassword, false);
        audits.write("account.password_change", account.id(), organizationOf(account.id()), "account", account.id(), null);
    }

    // 写入新密码摘要并设置强制改密标记；重置密码后旧会话全部失效。
    @Transactional
    public void setPassword(String accountId, String password, boolean forceChange) {
        String now = LocalDateTime.now().toString();
        accounts.updatePassword(passwords.hash(password), accountId);
        int updated = accounts.updateSecurity(forceChange ? 1 : 0, now, accountId);
        if (updated == 0) accounts.createSecurity(accountId, forceChange ? 1 : 0, now);
        // A reset invalidates every device, including sessions created before a concurrent reset committed.
        accounts.deleteAccountSessions(accountId);
    }

    // 把数据库行转换成接口可安全使用的账号主体，密码摘要不会被带出服务层。
    public AccountPrincipal principal(Map<String, Object> row) {
        return new AccountPrincipal(String.valueOf(row.get("id")), String.valueOf(row.get("username")),
                String.valueOf(row.get("display_name")), row.get("student_no") == null ? null : String.valueOf(row.get("student_no")),
                String.valueOf(row.get("role")), String.valueOf(row.get("status")), String.valueOf(row.get("created_at")),
                ((Number) row.getOrDefault("force_password_change", 0)).intValue());
    }

    // 查询账号所属组织；各种审计记录用它标记操作发生在哪个组织。
    public String organizationOf(String accountId) {
        return accounts.findOrganization(accountId)
                .map(row -> String.valueOf(row.get("organization_id"))).orElse(null);
    }

    // 会话令牌入库前统一计算 SHA-256 摘要，避免数据库泄露后直接获得登录凭证。
    static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    public record LoginResult(AccountPrincipal account, String token) {}
}
