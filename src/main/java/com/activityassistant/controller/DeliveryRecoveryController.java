// 保留活动提醒的权限校验与失败重试，避免重复创建提醒。
package com.activityassistant.controller;

import com.activityassistant.service.DeliveryRecoveryService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class DeliveryRecoveryController {
    private final DeliveryRecoveryService recovery;

    public DeliveryRecoveryController(DeliveryRecoveryService recovery) {
        this.recovery = recovery;
    }

    @PostMapping("/activities/{id}/reminders/{reminderId}/retry")
    public Map<String, Object> retryReminder(Authentication auth, @PathVariable String id, @PathVariable String reminderId) {
        return recovery.retryReminder(AuthController.required(auth), id, reminderId);
    }
}
