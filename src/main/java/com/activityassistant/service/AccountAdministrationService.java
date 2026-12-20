// 处理账号管理，包括受组织权限约束的密码重置。

package com.activityassistant.service;

import com.activityassistant.mapper.AccountAdministrationMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// 处理敏感账号操作。与可委派的工作台权限分开，班委不会自动取得重置密码或查审计的能力。
@Service
public class AccountAdministrationService {
    private final AccountAdministrationMapper accounts;
    private final AuthService auth;
    private final AuditService audits;
    private final StorageService storage;

    // 账号数据由 MyBatis 管理，认证服务统一改密与撤销会话，存储组件负责处理实际附件。
    public AccountAdministrationService(AccountAdministrationMapper accounts, AuthService auth,
                                        AuditService audits, StorageService storage) {
        this.accounts = accounts;
        this.auth = auth;
        this.audits = audits;
        this.storage = storage;
    }

    // 通过是否存在同意记录给登录状态增加隐私协议标记。
    public boolean hasAcceptedPrivacy(String accountId) {
        return accounts.findConsent(accountId).isPresent();
    }

    // 重置必须在同一事务内校验操作者、锁定目标、更新密码、撤销会话并写审计。
    @Transactional
    public Map<String, Object> resetPassword(AccountPrincipal manager, String accountId, String newPassword) {
        // 第一层只允许基础管理者，第二层在 SQL 中验证目标成员属于其管理的组织。
        if (!manager.isManager()) throw ApiException.forbidden("只有管理者可以重置成员密码");
        String organizationId = auth.organizationOf(manager.id());
        boolean allowed = accounts.lockResetTarget(accountId, organizationId, manager.id()).isPresent();
        if (!allowed) throw ApiException.forbidden("无权重置该账号密码");
        // true 表示下次登录必须修改临时密码，普通页面会被强制改密过滤器拦截。
        auth.setPassword(accountId, newPassword, true);
        audits.write("account.password_reset", manager.id(), organizationId, "account", accountId, null);
        return Map.of("status", "ok", "force_password_change", true);
    }

    // 按账号记录协议版本、接受时间和地址，重复同意时更新原记录。
    @Transactional
    public Map<String, String> acceptPrivacy(AccountPrincipal account, String remoteAddress) {
        accounts.saveConsent(account.id(), LocalDateTime.now().toString(), remoteAddress);
        return Map.of("status", "ok", "policy_version", "1.0");
    }

    // 操作审计只面向管理者，取其最早加入的组织，并把请求条数限制为 1 到 500。
    public Map<String, Object> auditLogs(AccountPrincipal account, int limit) {
        if (!account.isManager()) throw ApiException.forbidden("只有管理者可以查看审计日志");
        String organizationId = auth.organizationOf(account.id());
        List<Map<String, Object>> logs = accounts.listAuditLogs(organizationId, Math.min(Math.max(limit, 1), 500));
        return Map.of("logs", logs);
    }

    // 使用当前登录主体作为导出边界，按账号汇总本人记录。公开账号映射中没有密码摘要。
    public Map<String, Object> export(AccountPrincipal account) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("exported_at", LocalDateTime.now().toString());
        payload.put("account", account.toPublicMap());
        payload.put("login_methods", accounts.listLoginMethods(account.id()));
        payload.put("classes", accounts.listClasses(account.id()));
        payload.put("submissions", accounts.listSubmissions(account.id()));
        payload.put("privacy_consents", accounts.listConsents(account.id()));
        return payload;
    }

    // 注销清除登录关系、成员关联和个人记录。数据库事务可回滚 SQL，外部存储的文件删除不随 SQL 回滚。
    @Transactional
    public Map<String, String> deleteAccount(AccountPrincipal account) {
        // 管理者仍有组织管理责任，不能走普通参与者的直接注销流程。
        if (account.isManager()) throw ApiException.badRequest("管理者需要先转移或删除名下组织，暂时不能直接注销");
        // 锁定账号后再列出待处理文件，使与该行互斥的其他写操作等待。
        accounts.lockAccount(account.id());
        accounts.listFileKeys(account.id())
                .forEach(asset -> storage.delete(String.valueOf(asset.get("storage_key"))));
        // 先保留原组织列表并分别写入审计，删除成员关系后将无法再查到这些归属。
        List<Map<String, Object>> organizations = accounts.listOrganizations(account.id());
        organizations.forEach(org -> audits.write("account.delete", account.id(), String.valueOf(org.get("organization_id")), "account", account.id(), null));
        // 先撤销所有会话及其他登录凭据，连同尚未消费的验证码和扫码状态一起清理。
        accounts.deleteSessions(account.id());
        accounts.deleteLoginMethods(account.id());
        accounts.deletePhoneChallenges(account.id());
        accounts.deleteWechatStates(account.id());
        // 再清理同意记录、班级与组织关系。删除组织成员行会通过外键级联删除附加角色授权。
        accounts.deleteConsents(account.id());
        accounts.deleteClassMemberships(account.id());
        accounts.deleteAssignments(account.id());
        accounts.deleteAssets(account.id());
        accounts.deleteOrganizationMemberships(account.id());
        // 最后匿名化账号并标记为 deleted。数据库触发器据此清理紧急联系电话密文。
        accounts.anonymizeAccount("deleted-" + UUID.randomUUID().toString().replace("-", ""), UUID.randomUUID().toString(), account.id());
        return Map.of("status", "deleted", "deleted_at", LocalDateTime.now().toString());
    }
}
