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

/** 控制器上的 Audited 负责记录结果，服务上的 DecryptValidated 负责转换参数。两者都依赖 Spring 代理。 */
@Aspect
@Component
public class WorkspaceAspect {
    private final AuditService audit;
    private final SecurityKeys keys;
    private final WorkspaceService workspace;
    private final TransactionTemplate transaction;

    // 事务模板负责划定提交与回滚边界。控制器调用服务时，默认传播方式会让服务加入同一事务。
    public WorkspaceAspect(AuditService audit, SecurityKeys keys, WorkspaceService workspace,
                           PlatformTransactionManager manager) {
        this.workspace = workspace;
        this.audit = audit;
        this.keys = keys;
        this.transaction = new TransactionTemplate(manager);
    }

    // 匹配带 Audited 的方法并绑定注解对象。仅写入固定结果值，不序列化请求体、令牌或异常文本。
    @Around("@annotation(action)")
    public Object audit(ProceedingJoinPoint call, Audited action) throws Throwable {
        // 当前受审计方法约定首参是登录主体，第二个参数可能是组织 ID，也可能是个人表单对象。
        // 只接收符合格式的字符串作为组织标识，个人联系方式的审计不归入组织。
        Object[] args = call.getArgs();
        var actor = (AccountPrincipal) args[0];
        String org = args[1] instanceof String id && id.matches("[a-zA-Z0-9_-]{1,32}") ? id : null;
        try {
            // 将目标调用和成功审计放进同一事务。任一写入失败，两者都不能单独提交。
            return transaction.execute(status -> {
                Object result;
                try {
                    // proceed 继续执行后续拦截器和目标方法。省略这一行会导致业务方法没有执行。
                    result = call.proceed();
                } catch (RuntimeException | Error e) {
                    // 原样抛出运行时异常和错误，保留原来的错误类型与回滚行为。
                    throw e;
                } catch (Throwable e) {
                    // 事务回调不允许直接抛出受检异常，包装时保留原因，方便追踪异常来源。
                    throw new IllegalStateException("工作台操作失败",e);
                }
                // 能执行到这里说明目标方法已正常返回。写入成功记录后，事务模板才尝试提交。
                audit.write(action.value(),actor.id(),org,"workspace",org,Map.of("result","success"));
                return result;
            });
        } catch (RuntimeException error) {
            // 业务事务已失败。此时另行尝试写失败审计，避免失败记录随业务数据一起回滚。
            try {
                // 对失败请求重新核对成员关系，避免伪造路径把失败日志写进无关组织的审计列表。
                String visibleOrg = org != null && workspace.member(actor,org) ? org : null;
                audit.write(action.value(),actor.id(),visibleOrg,"workspace",org,Map.of("result","failure"));
            } catch (RuntimeException auditFailure) {
                // 审计写入也失败时，把第二个异常附加到原异常，保留最初导致请求失败的原因。
                error.addSuppressed(auditFailure);
            }
            // 交给统一异常处理器生成 HTTP 响应，不能把失败伪装成成功。
            throw error;
        }
    }

    // 环绕通知从方法注解中读取 pattern。目标方法必须经 Spring 代理调用，同类内部直接调用不会经过该切面。
    @Around("@annotation(rule)")
    public Object decrypt(ProceedingJoinPoint call, DecryptValidated rule) throws Throwable {
        Object[] args = call.getArgs();
        // 校验约定的参数顺序。反射取出的 long 版本号会装箱成 Long，第三项按字符串密文处理。
        if (args.length != 3 || !(args[0] instanceof AccountPrincipal actor) || !(args[1] instanceof Long version))
            throw new IllegalStateException("解密方法需要账号、版本和密文");
        // 从当前登录账号和版本重新构造 OAEP 标签。即使拿到别人的密文，也无法用自己的账号标签解开。
        String plain = keys.decrypt((String) args[2], ContactService.label(actor,version));
        // 解密通过后再检查手机号格式。非法明文在此终止，不会执行后面的数据库写入。
        if (!plain.matches(rule.pattern())) throw ApiException.badRequest("手机号格式错误");
        // 只替换密文所在的参数。proceed(args) 继续调用原方法，因此 ContactService.save 收到的是校验后的明文。
        args[2] = plain;
        return call.proceed(args);
    }
}
