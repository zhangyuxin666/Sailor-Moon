package com.activityassistant.service;

import com.activityassistant.support.TraceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Login logging uses a separate transaction so failed attempts survive the login rollback. */
@Service
//	记录登录成功和失败
public class LoginLogService {
    private final LogService logs;

    public LoginLogService(LogService logs) {
        this.logs = logs;
    }
    //登录失败时业务事务可能回滚，因此日志使用独立事务保存。
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void success(String accountId, String organizationId, String username,
                        String ipAddress, String userAgent) {
        logs.recordLogin(trace(), organizationId, accountId, username, ipAddress, userAgent, true, null);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failure(String accountId, String organizationId, String username,
                        String ipAddress, String userAgent, String reason) {
        logs.recordLogin(trace(), organizationId, accountId, username, ipAddress, userAgent, false, reason);
    }

    private String trace() {
        String value = TraceContext.current();
        return value == null ? "unavailable" : value;
    }
}
