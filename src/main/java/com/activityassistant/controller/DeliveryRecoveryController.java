// 提供投递结果核对与提醒重试入口。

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

    @PostMapping("/activities/{id}/deliveries/{deliveryId}/check")
    public Map<String, Object> check(Authentication auth, @PathVariable String id, @PathVariable String deliveryId) {
        return recovery.check(AuthController.required(auth), id, deliveryId);
    }

    @PostMapping("/activities/{id}/reminders/{reminderId}/retry")
    public Map<String, Object> retryReminder(Authentication auth, @PathVariable String id, @PathVariable String reminderId) {
        return recovery.retryReminder(AuthController.required(auth), id, reminderId);
    }
}
