package com.activityassistant.security;

import com.activityassistant.service.AuditService;
import com.activityassistant.service.SecurityKeys;
import com.activityassistant.service.WorkspaceService;
import com.activityassistant.support.ApiException;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.*;
import org.springframework.stereotype.Component;
import java.util.Map;

@Aspect
@Component
public class WorkspaceAspect {
    private final AuditService audit;
    private final SecurityKeys keys;

    private final WorkspaceService workspace;

    public WorkspaceAspect(AuditService audit, SecurityKeys keys, WorkspaceService workspace) {
        this.workspace = workspace;
        this.audit = audit;
        this.keys = keys;
    }

    // Controller boundary surrounds the service transaction. Never serialize arguments.
    @Around("@annotation(action)")
    public Object audit(ProceedingJoinPoint call, Audited action) throws Throwable {
        Object[] args = call.getArgs();
        var actor = (AccountPrincipal) args[0];
        String org = args[1] instanceof String id && id.matches("[a-zA-Z0-9_-]{1,32}") ? id : null;
        boolean success = false;
        try {
            Object result = call.proceed();
            success = true;
            return result;
        } finally {
            String visibleOrg = org != null && (success || workspace.member(actor,org)) ? org : null;
            audit.write(action.value(),actor.id(),visibleOrg,"workspace",org,
                    Map.of("result", success ? "success" : "failure"));
        }
    }

    @Around("@annotation(rule)")
    public Object decrypt(ProceedingJoinPoint call, DecryptValidated rule) throws Throwable {
        Object[] args = call.getArgs();
        String plain = keys.decrypt((String) args[1]);
        if (!plain.matches(rule.pattern())) throw ApiException.badRequest("手机号格式错误");
        args[1] = plain;
        return call.proceed(args);
    }
}
