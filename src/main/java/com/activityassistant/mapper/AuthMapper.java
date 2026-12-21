// 账号、组织成员关系和会话认证 SQL。

package com.activityassistant.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Map;
import java.util.Optional;

// MyBatis 根据接口注解生成 SQL 实现。占位符绑定参数，查询结果由服务层映射为账号主体。
@Mapper
public interface AuthMapper {
    // 初始化页只关心是否已有账号，找到一行即可停止扫描。
    @Select("""
            SELECT 1
            FROM accounts LIMIT 1
            """)
    Map<String, Object> findAnyAccountRow();

    // 默认方法把无结果的 null 转成 Optional，调用方可显式判断存在性。
    default Optional<Map<String, Object>> findAnyAccount() {
        return Optional.ofNullable(findAnyAccountRow());
    }

    // 按令牌摘要连接会话和账号，同时检查未过期、账号启用。左连接安全设置以兼容旧账号。
    @Select("""
            SELECT a.*, COALESCE(s.force_password_change, 0) AS force_password_change
            FROM auth_sessions x JOIN accounts a ON a.id=x.account_id
            LEFT JOIN account_security s ON s.account_id=a.id
            WHERE x.token_hash=#{tokenHash} AND x.expires_at>#{now} AND a.status='active'
            """)
    Map<String, Object> findSessionRow(@Param("tokenHash") String tokenHash, @Param("now") String now);

    // 已退出、过期和账号停用都表现为没有可用会话，由过滤器统一处理。
    default Optional<Map<String, Object>> findSession(String tokenHash, String now) {
        return Optional.ofNullable(findSessionRow(tokenHash, now));
    }

    // 新账号建立初始安全状态，后续管理员重置密码时更新强制改密标记。
    @Insert("""
            INSERT INTO account_security (account_id, force_password_change, failed_logins, password_changed_at)
            VALUES (#{accountId}, 0, 0, #{now})
            """)
    void initializeSecurity(@Param("accountId") String accountId, @Param("now") String now);

    // 管理者注册时创建独立组织，ownerId 记录创建者身份。
    @Insert("""
            INSERT INTO organizations (id, name, owner_account_id, created_at)
            VALUES (#{id}, #{name}, #{ownerId}, #{now})
            """)
    void createOrganization(@Param("id") String id, @Param("name") String name, @Param("ownerId") String ownerId, @Param("now") String now);

    // 组织所有者还要出现在成员关系表中，授权视图才能按组织识别其管理身份。
    @Insert("""
            INSERT INTO organization_members (organization_id, account_id, role, created_at)
            VALUES (#{organizationId}, #{accountId}, 'owner', #{now})
            """)
    void grantOwner(@Param("organizationId") String organizationId, @Param("accountId") String accountId, @Param("now") String now);

    // 记录用户同意的协议版本和时间，供登录状态查询与数据导出使用。
    @Insert("""
            INSERT INTO privacy_consents (account_id, policy_version, accepted_at)
            VALUES (#{accountId}, '1.0', #{now})
            """)
    void recordConsent(@Param("accountId") String accountId, @Param("now") String now);

    // 仅回读刚创建的账号。新账号未被管理员重置密码，强制改密值初始化为 0。
    @Select("""
            SELECT a.*, 0 AS force_password_change
            FROM accounts a
            WHERE id=#{accountId}
            """)
    Map<String, Object> findNewAccountRow(@Param("accountId") String accountId);

    // 找不到刚插入的行时返回空值，由上层决定是否回滚当前注册事务。
    default Optional<Map<String, Object>> findNewAccount(String accountId) {
        return Optional.ofNullable(findNewAccountRow(accountId));
    }

    // 预查只取常量 1，减少无关字段读取。并发重复用户名仍由唯一约束处理。
    @Select("""
            SELECT 1
            FROM accounts
            WHERE username=#{username}
            """)
    Map<String, Object> findUsernameRow(@Param("username") String username);

    // 注册服务只使用查询结果是否存在，不需要暴露其他用户资料。
    default Optional<Map<String, Object>> findUsername(String username) {
        return Optional.ofNullable(findUsernameRow(username));
    }

    // 密码登录只匹配启用账号。FOR UPDATE OF a 锁住账号表的行，与改密操作串行，避免校验和发放会话之间密码被替换。
    @Select("""
            SELECT a.*, COALESCE(s.force_password_change,0) AS force_password_change
            FROM accounts a
            LEFT JOIN account_security s ON s.account_id=a.id
            WHERE a.username=#{username} AND a.status='active' FOR UPDATE OF a
            """)
    Map<String, Object> findLoginAccountRow(@Param("username") String username);

    // 未找到账号时由认证服务统一返回登录失败提示。
    default Optional<Map<String, Object>> findLoginAccount(String username) {
        return Optional.ofNullable(findLoginAccountRow(username));
    }

    // passwordHash 已在服务层完成加盐派生，不能把原始密码填到此参数中。
    @Insert("""
            INSERT INTO accounts (id, username, display_name, student_no, password_hash, role, status, created_at)
            VALUES (#{id}, #{username}, #{displayName}, #{studentNo}, #{passwordHash}, #{role}, 'active', #{now})
            """)
    void createAccount(@Param("id") String id, @Param("username") String username, @Param("displayName") String displayName, @Param("studentNo") String studentNo, @Param("passwordHash") String passwordHash, @Param("role") String role, @Param("now") String now);

    // 版本比较和写入放在同一条 SQL 内，防止两台设备同时提交时互相覆盖。
    @Update("""
            UPDATE accounts
            SET appearance_index=#{index}, appearance_version=appearance_version+1
            WHERE id=#{accountId} AND status='active' AND appearance_version=#{version}
            """)
    int updateAppearance(@Param("accountId") String accountId, @Param("index") int index,
                         @Param("version") long version);

    // 会话表以令牌摘要区分不同设备，记录账号、创建时间和到期时间，支持按令牌或账号撤销。
    @Insert("""
            INSERT INTO auth_sessions (token_hash, account_id, expires_at, created_at)
            VALUES (#{tokenHash}, #{accountId}, #{expiresAt}, #{now})
            """)
    void createSession(@Param("tokenHash") String tokenHash, @Param("accountId") String accountId, @Param("expiresAt") String expiresAt, @Param("now") String now);

    // 退出登录按令牌摘要删除当前会话。再次退出时即使没有匹配行也无需报错。
    @Delete("""
            DELETE
            FROM auth_sessions
            WHERE token_hash=#{tokenHash}
            """)
    void deleteSession(@Param("tokenHash") String tokenHash);

    // 主动改密读取当前密码摘要时加行锁，直到外层事务完成。
    @Select("""
            SELECT password_hash
            FROM accounts
            WHERE id=#{accountId} FOR UPDATE
            """)
    String lockPasswordRow(@Param("accountId") String accountId);

    // Optional 表示账号可能已经不存在，避免把缺失值误当成空密码。
    default Optional<String> lockPassword(String accountId) {
        return Optional.ofNullable(lockPasswordRow(accountId));
    }

    // 将新的密码摘要覆盖旧值，后续登录只会读取新摘要。
    @Update("""
            UPDATE accounts
            SET password_hash=#{passwordHash}
            WHERE id=#{accountId}
            """)
    void updatePassword(@Param("passwordHash") String passwordHash, @Param("accountId") String accountId);

    // 更新标记并返回影响行数。返回零说明要走下方补建安全记录的分支。
    @Update("""
            UPDATE account_security
            SET force_password_change=#{forceChange}, failed_logins=0, locked_until=NULL, password_changed_at=#{now}
            WHERE account_id=#{accountId}
            """)
    int updateSecurity(@Param("forceChange") int forceChange, @Param("now") String now, @Param("accountId") String accountId);

    // 旧版账号可能缺少对应安全设置，补写时也要带上本次是否强制改密的决定。
    @Insert("""
            INSERT INTO account_security (account_id, force_password_change, failed_logins, password_changed_at)
            VALUES (#{accountId}, #{forceChange}, 0, #{now})
            """)
    void createSecurity(@Param("accountId") String accountId, @Param("forceChange") int forceChange, @Param("now") String now);

    // 改密时同时清除各渠道未使用的验证码，防止旧验证码再次登录或覆盖新密码。
    @Delete("""
            WITH revoke_phone AS (DELETE FROM phone_login_challenges WHERE account_id=#{accountId}),
                 revoke_email AS (DELETE FROM email_login_challenges WHERE account_id=#{accountId})
            DELETE
            FROM auth_sessions
            WHERE account_id=#{accountId}
            """)
    void deleteAccountSessions(@Param("accountId") String accountId);

    // 传统日志取最早加入的组织。此查询只返回一行，不能据此推断账号在其他组织中的权限。
    @Select("""
            SELECT organization_id
            FROM organization_members
            WHERE account_id=#{accountId}
            ORDER BY created_at LIMIT 1
            """)
    Map<String, Object> findOrganizationRow(@Param("accountId") String accountId);

    // 尚未加入组织的参与者仍可有账号，调用方必须能处理无组织的情况。
    default Optional<Map<String, Object>> findOrganization(String accountId) {
        return Optional.ofNullable(findOrganizationRow(accountId));
    }
}
