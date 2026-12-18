package com.activityassistant.security;

import com.activityassistant.service.AuditService;
import com.activityassistant.service.ContactService;
import com.activityassistant.service.SecurityKeys;
import com.activityassistant.service.WorkspaceService;
import com.activityassistant.support.ApiException;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.*;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Map;

@Aspect
@Component
public class WorkspaceAspect {
    private final AuditService audit;
    private final SecurityKeys keys;
    private final WorkspaceService workspace;
    private final TransactionTemplate transaction;

    public WorkspaceAspect(AuditService audit, SecurityKeys keys, WorkspaceService workspace,
                           PlatformTransactionManager manager) {
        this.workspace = workspace;
        this.audit = audit;
        this.keys = keys;
        this.transaction = new TransactionTemplate(manager);
    }

    // Only controlled result values are persisted. No request bodies, tokens or exception text.
    @Around("@annotation(action)")
    public Object audit(ProceedingJoinPoint call, Audited action) throws Throwable {
        Object[] args = call.getArgs();
        var actor = (AccountPrincipal) args[0];
        String org = args[1] instanceof String id && id.matches("[a-zA-Z0-9_-]{1,32}") ? id : null;
        try {
            return transaction.execute(status -> {
                Object result;
                try {
                    result = call.proceed();
                } catch (RuntimeException | Error e) {
                    throw e;
                } catch (Throwable e) {
                    throw new IllegalStateException("工作台操作失败",e);
                }
                audit.write(action.value(),actor.id(),org,"workspace",org,Map.of("result","success"));
                return result;
            });
        } catch (RuntimeException error) {
            // The business transaction has rolled back. Preserve the original HTTP failure.
            try {
                String visibleOrg = org != null && workspace.member(actor,org) ? org : null;
                audit.write(action.value(),actor.id(),visibleOrg,"workspace",org,Map.of("result","failure"));
            } catch (RuntimeException auditFailure) {
                error.addSuppressed(auditFailure);
            }
            throw error;
        }
    }

    @Around("@annotation(rule)")
    public Object decrypt(ProceedingJoinPoint call, DecryptValidated rule) throws Throwable {
        Object[] args = call.getArgs();
        if (args.length != 3 || !(args[0] instanceof AccountPrincipal actor) || !(args[1] instanceof Long version))
            throw new IllegalStateException("解密方法需要账号、版本和密文");
        String plain = keys.decrypt((String) args[2], ContactService.label(actor,version));
        if (!plain.matches(rule.pattern())) throw ApiException.badRequest("手机号格式错误");
        args[2] = plain;
        return call.proceed(args);
    }
}
