package com.activityassistant.service;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.config.AppProperties;
import com.activityassistant.mapper.AuthMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.PasswordHasher;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AuthService {
    public static final String SESSION_COOKIE = "activity_session";

    private final AuthMapper accounts;
    private final PasswordHasher passwords;
    private final AppProperties properties;
    private final AuditService audits;
<<<<<<< Updated upstream
    private final SecureRandom random = new SecureRandom();
    private final Map<String, List<Long>> loginAttempts = new ConcurrentHashMap<>();

    public AuthService(AuthMapper accounts, PasswordHasher passwords, AppProperties properties, AuditService audits) {
=======
    private final TransactionOperations loginTransaction;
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
    @org.springframework.beans.factory.annotation.Autowired
    public AuthService(AuthMapper accounts, PasswordHasher passwords, AppProperties properties,
                       AuditService audits, TransactionOperations loginTransaction) {
>>>>>>> Stashed changes
        this.accounts = accounts;
        this.passwords = passwords;
        this.properties = properties;
        this.audits = audits;
        this.loginTransaction = loginTransaction;
    }

    // 直接构造的单元测试使用模拟 mapper，数据库测试由外层测试事务负责回滚。
    AuthService(AuthMapper accounts, PasswordHasher passwords, AppProperties properties, AuditService audits) {
        this(accounts, passwords, properties, audits, TransactionOperations.withoutTransaction());
    }

    public boolean initialized() {
        return accounts.findAnyAccount().isPresent();
    }

    public Optional<AccountPrincipal> findByRawToken(String token) {
        if (token == null || token.isBlank()) return Optional.empty();
        return accounts.findSession(sha256(token), LocalDateTime.now().toString()).map(this::principal);
    }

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

<<<<<<< Updated upstream
    @Transactional
    public LoginResult login(ApiModels.LoginRequest body, String remoteAddress) {
        String key = remoteAddress + ":" + body.username();
        long cutoff = System.currentTimeMillis() - 300_000;
        List<Long> recent = new ArrayList<>(loginAttempts.getOrDefault(key, List.of()));
        recent.removeIf(stamp -> stamp < cutoff);
        if (recent.size() >= 5) throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "登录失败次数过多，请 5 分钟后再试");
        Map<String, Object> row = accounts.findLoginAccount(body.username()).orElse(null);
        if (row == null || !passwords.verify(body.password(), String.valueOf(row.get("password_hash")))) {
            recent.add(System.currentTimeMillis());
            loginAttempts.put(key, recent);
            throw new ApiException(org.springframework.http.HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }
        loginAttempts.remove(key);
        AccountPrincipal principal = principal(row);
        return new LoginResult(principal, createSession(principal.id()));
=======
    // 用户名密码登录：先限流，再查询账号、验证密码摘要并创建新会话。
    public LoginResult login(ApiModels.LoginRequest body, String remoteAddress) {
        return login(body, remoteAddress, "");
    }

    // 浏览器入口还带上 User-Agent，便于区分登录设备。上面的重载在缺少该信息时传空字符串。
    public LoginResult login(ApiModels.LoginRequest body, String remoteAddress, String userAgent) {
        // 第一步，用来源地址和用户名的摘要作为限流键。密码验证前预占次数，成功后清零。
        String key = sha256(remoteAddress + ":" + body.username());
        boolean distributed = shared != null && shared.enabled();
        // 只选择一种计数方式。超出限制时先记录 RATE_LIMITED 再返回 429，跳过耗时的密码派生。
        if (distributed ? shared.limited(key) : local.limited(key,System.currentTimeMillis())) {
            if (loginLogs != null) loginLogs.failure(null, null, body.username(), remoteAddress, userAgent, "RATE_LIMITED");
            throw new ApiException(org.springframework.http.HttpStatus.TOO_MANY_REQUESTS, "登录失败次数过多，请 5 分钟后再试");
        }

        // 行锁覆盖密码校验与发放会话。先归还连接再写日志，避免同时登录时耗尽连接池。
        var attempt = loginTransaction.execute(status -> authenticate(body));
        if (attempt.result() == null) {
            if (loginLogs != null) {
                loginLogs.failure(attempt.accountId(), attempt.organizationId(), body.username(), remoteAddress, userAgent,
                        "INVALID_CREDENTIALS");
            }
            throw new ApiException(org.springframework.http.HttpStatus.UNAUTHORIZED, "用户名或密码错误");
        }

        if (distributed) shared.clear(key);
        else local.clear(key);
        if (loginLogs != null) {
            loginLogs.success(attempt.accountId(), attempt.organizationId(), attempt.result().account().username(),
                    remoteAddress, userAgent);
        }
        return attempt.result();
    }

    private record LoginAttempt(String accountId, String organizationId, LoginResult result) {}

    private LoginAttempt authenticate(ApiModels.LoginRequest body) {
        var row = accounts.findLoginAccount(body.username()).orElse(null);
        if (row == null) return new LoginAttempt(null, null, null);
        String accountId = String.valueOf(row.get("id"));
        String organizationId = loginLogs == null ? null : organizationOf(accountId);
        if (!passwords.verify(body.password(), String.valueOf(row.get("password_hash")))) {
            return new LoginAttempt(accountId, organizationId, null);
        }
        return new LoginAttempt(accountId, organizationId, new LoginResult(principal(row), createSession(accountId)));
>>>>>>> Stashed changes
    }

    public String createAccount(String username, String displayName, String password, String role, String studentNo) {
        String id = Ids.accountId();
        accounts.createAccount(id, username.trim(), displayName.trim(),
                studentNo == null ? "" : studentNo.trim(), passwords.hash(password), role, LocalDateTime.now().toString());
        return id;
    }

    public String createSession(String accountId) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime now = LocalDateTime.now();
        accounts.createSession(sha256(token), accountId, now.plusDays(properties.sessionDays()).toString(), now.toString());
        return token;
    }

    public void logout(String rawToken) {
        if (rawToken != null && !rawToken.isBlank()) accounts.deleteSession(sha256(rawToken));
    }

    @Transactional
    public void changePassword(AccountPrincipal account, String currentPassword, String newPassword) {
        String encoded = accounts.lockPassword(account.id()).orElseThrow();
        if (!passwords.verify(currentPassword, encoded)) throw ApiException.badRequest("当前密码错误");
        if (passwords.verify(newPassword, encoded)) throw ApiException.badRequest("新密码不能与当前密码相同");
        setPassword(account.id(), newPassword, false);
        audits.write("account.password_change", account.id(), organizationOf(account.id()), "account", account.id(), null);
    }

    @Transactional
    public void setPassword(String accountId, String password, boolean forceChange) {
        String now = LocalDateTime.now().toString();
        accounts.updatePassword(passwords.hash(password), accountId);
        int updated = accounts.updateSecurity(forceChange ? 1 : 0, now, accountId);
        if (updated == 0) accounts.createSecurity(accountId, forceChange ? 1 : 0, now);
        // A reset invalidates every device, including sessions created before a concurrent reset committed.
        accounts.deleteAccountSessions(accountId);
    }

    public AccountPrincipal principal(Map<String, Object> row) {
        return new AccountPrincipal(String.valueOf(row.get("id")), String.valueOf(row.get("username")),
                String.valueOf(row.get("display_name")), row.get("student_no") == null ? null : String.valueOf(row.get("student_no")),
                String.valueOf(row.get("role")), String.valueOf(row.get("status")), String.valueOf(row.get("created_at")),
                ((Number) row.getOrDefault("force_password_change", 0)).intValue());
    }

    public String organizationOf(String accountId) {
        return accounts.findOrganization(accountId)
                .map(row -> String.valueOf(row.get("organization_id"))).orElse(null);
    }

    static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    public record LoginResult(AccountPrincipal account, String token) {}
}
