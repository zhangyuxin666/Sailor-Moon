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

@Service
public class AccountAdministrationService {
    private final AccountAdministrationMapper accounts;
    private final AuthService auth;
    private final AuditService audits;
    private final StorageService storage;

    public AccountAdministrationService(AccountAdministrationMapper accounts, AuthService auth,
                                        AuditService audits, StorageService storage) {
        this.accounts = accounts;
        this.auth = auth;
        this.audits = audits;
        this.storage = storage;
    }

    public boolean hasAcceptedPrivacy(String accountId) {
        return accounts.findConsent(accountId).isPresent();
    }

    @Transactional
    public Map<String, Object> resetPassword(AccountPrincipal manager, String accountId, String newPassword) {
        if (!manager.isManager()) throw ApiException.forbidden("只有管理者可以重置成员密码");
        String organizationId = auth.organizationOf(manager.id());
        boolean allowed = accounts.lockResetTarget(accountId, organizationId, manager.id()).isPresent();
        if (!allowed) throw ApiException.forbidden("无权重置该账号密码");
        auth.setPassword(accountId, newPassword, true);
        audits.write("account.password_reset", manager.id(), organizationId, "account", accountId, null);
        return Map.of("status", "ok", "force_password_change", true);
    }

    @Transactional
    public Map<String, String> acceptPrivacy(AccountPrincipal account, String remoteAddress) {
        accounts.saveConsent(account.id(), LocalDateTime.now().toString(), remoteAddress);
        return Map.of("status", "ok", "policy_version", "1.0");
    }

    public Map<String, Object> auditLogs(AccountPrincipal account, int limit) {
        if (!account.isManager()) throw ApiException.forbidden("只有管理者可以查看审计日志");
        String organizationId = auth.organizationOf(account.id());
        List<Map<String, Object>> logs = accounts.listAuditLogs(organizationId, Math.min(Math.max(limit, 1), 500));
        return Map.of("logs", logs);
    }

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

    @Transactional
    public Map<String, String> deleteAccount(AccountPrincipal account) {
        if (account.isManager()) throw ApiException.badRequest("管理者需要先转移或删除名下组织，暂时不能直接注销");
        accounts.lockAccount(account.id());
        accounts.listFileKeys(account.id())
                .forEach(asset -> storage.delete(String.valueOf(asset.get("storage_key"))));
        List<Map<String, Object>> organizations = accounts.listOrganizations(account.id());
        organizations.forEach(org -> audits.write("account.delete", account.id(), String.valueOf(org.get("organization_id")), "account", account.id(), null));
        accounts.deleteSessions(account.id());
        accounts.deleteLoginMethods(account.id());
        accounts.deletePhoneChallenges(account.id());
        accounts.deleteWechatStates(account.id());
        accounts.deleteConsents(account.id());
        accounts.deleteClassMemberships(account.id());
        accounts.deleteAssignments(account.id());
        accounts.deleteAssets(account.id());
        accounts.deleteOrganizationMemberships(account.id());
        accounts.anonymizeAccount("deleted-" + UUID.randomUUID().toString().replace("-", ""), UUID.randomUUID().toString(), account.id());
        return Map.of("status", "deleted", "deleted_at", LocalDateTime.now().toString());
    }
}
