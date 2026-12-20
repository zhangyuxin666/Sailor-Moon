// 保留活动提醒的权限校验与失败重试，避免重复创建提醒。
package com.activityassistant.service;

import com.activityassistant.mapper.DeliveryRecoveryMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class DeliveryRecoveryService {
    private final DeliveryRecoveryMapper recovery;
    private final ActivityGate gate;
    public DeliveryRecoveryService(DeliveryRecoveryMapper recovery, ActivityGate gate) {
        this.recovery = recovery;
        this.gate = gate;
    }

    public Map<String, Object> retryReminder(AccountPrincipal actor, String id, String reminderId) {
        return gate.during(id, true, () -> {
            gate.active(gate.owner(id, actor));
            var reminder = recovery.findReminder(reminderId, id)
                    .orElseThrow(() -> ApiException.notFound("提醒不存在"));
            String status = String.valueOf(reminder.get("status"));
            if ("sent".equals(status) || "scheduled".equals(status)) {
                return Map.of("status", status, "idempotent", true);
            }
            if (!"failed".equals(status)) throw ApiException.badRequest("请先核对未知投递；已取消的提醒不能重发");
            if (recovery.requeueReminderJob(reminderId) != 1) {
                throw ApiException.badRequest("执行状态已变化，请刷新后重试");
            }
            recovery.scheduleReminder(reminderId);
            gate.audit(id, actor.id(), "reminder.retry", "reminder", reminderId, Map.of());
            return Map.of("status", "scheduled");
        });
    }
}
