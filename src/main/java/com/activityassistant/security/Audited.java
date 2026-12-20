package com.activityassistant.security;

import java.lang.annotation.*;

/** 运行时保留在方法上，Spring 切面可通过 @annotation(action) 取得这次调用的审计配置。 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Audited {
    // 动作名称由开发者写在注解中，例如 workspace.role.assign。审计只取动作名，不拼接用户输入。
    String value();
}
