package com.activityassistant.service;

import com.activityassistant.support.TraceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

// 登录结果单独开启事务记录，密码错误导致认证事务回滚时，仍可保留失败尝试的证据。
@Service
public class LoginLogService {
    private final LogService logs;

    // 日志内容和持久化交给 LogService，这个组件负责登录日志的事务边界。
    public LoginLogService(LogService logs) {
        this.logs = logs;
    }

    // REQUIRES_NEW 会挂起调用方事务，用独立事务记录密码校验成功的事件。
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void success(String accountId, String organizationId, String username,
                        String ipAddress, String userAgent) {
        logs.recordLogin(trace(), organizationId, accountId, username, ipAddress, userAgent, true, null);
    }

    // 登录失败可能还没有匹配到账号，允许账号或组织为空。记录原因码，不记录尝试的密码。
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failure(String accountId, String organizationId, String username,
                        String ipAddress, String userAgent, String reason) {
        logs.recordLogin(trace(), organizationId, accountId, username, ipAddress, userAgent, false, reason);
    }

    // 复用当前请求的追踪号，无请求上下文时使用明确的占位值。
    private String trace() {
        String value = TraceContext.current();
        return value == null ? "unavailable" : value;
    }
}
