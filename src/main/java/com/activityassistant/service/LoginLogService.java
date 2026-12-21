package com.activityassistant.service;

import com.activityassistant.support.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

// 登录事务完成后补充追踪号，独立写入事务只由 LogService.recordLogin 开启。
@Service
public class LoginLogService {
    private static final Logger log = LoggerFactory.getLogger(LoginLogService.class);
    private final LogService logs;

    public LoginLogService(LogService logs) {
        this.logs = logs;
    }

    public void success(String accountId, String organizationId, String username,
                        String ipAddress, String userAgent) {
        record(accountId, organizationId, username, ipAddress, userAgent, true, null);
    }

    // 登录失败可能还没有匹配到账号，允许账号或组织为空。记录原因码，不记录尝试的密码。
    public void failure(String accountId, String organizationId, String username,
                        String ipAddress, String userAgent, String reason) {
        record(accountId, organizationId, username, ipAddress, userAgent, false, reason);
    }

    private void record(String accountId, String organizationId, String username, String ipAddress,
                        String userAgent, boolean success, String reason) {
        try {
            logs.recordLogin(trace(), organizationId, accountId, username, ipAddress, userAgent, success, reason);
        } catch (TransactionException failure) {
            // 建立或提交日志事务发生在代理层，不能让日志连接超时覆盖登录结果。
            log.warn("Login log transaction failed: {}", failure.getClass().getSimpleName());
        }
    }

    // 复用当前请求的追踪号，无请求上下文时使用明确的占位值。
    private String trace() {
        String value = TraceContext.current();
        return value == null ? "unavailable" : value;
    }
}
