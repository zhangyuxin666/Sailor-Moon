package com.activityassistant.controller;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.AuthService;
import com.activityassistant.service.LogService;
import com.activityassistant.support.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/logs")
//提供日志查询接口
public class LogController {
    private final LogService logs;
    private final AuthService auth;

    public LogController(LogService logs, AuthService auth) {
        this.logs = logs;
        this.auth = auth;
    }

    @GetMapping("/overview")
    Map<String, Object> overview(Authentication authentication,
                                 @RequestParam(defaultValue = "7") int days,
                                 @RequestParam(defaultValue = "80") int limit,
                                 @RequestParam(defaultValue = "") String q) {
        AccountPrincipal actor = manager(authentication);
        String organizationId = auth.organizationOf(actor.id());
        if (organizationId == null || organizationId.isBlank()) {
            throw ApiException.forbidden("账号尚未加入组织");
        }
        return logs.overview(organizationId, days, q, limit);
    }

    @PostMapping("/demo-error")
    Map<String, Object> demoError(Authentication authentication) {
        manager(authentication);
        throw new IllegalStateException("SIMULATED_BACKEND_FAILURE");
    }

    private AccountPrincipal manager(Authentication authentication) {
        AccountPrincipal actor = AuthController.required(authentication);
        if (!actor.isManager()) {
            throw new ApiException(HttpStatus.FORBIDDEN, "只有管理者可以查看日志中心");
        }
        return actor;
    }
}
