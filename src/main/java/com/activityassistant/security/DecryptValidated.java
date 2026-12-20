package com.activityassistant.security;

import java.lang.annotation.*;

/** 此注解只声明校验规则。实际的解密和拒绝逻辑由 WorkspaceAspect.decrypt 在目标方法执行前完成。 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DecryptValidated {
    // 调用 String.matches 对整段明文做正则匹配。当前手机号规则检查格式，不能证明号码归属。
    String pattern();
}
