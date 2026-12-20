package com.activityassistant.service;

import com.activityassistant.support.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/** 同一个事务内写入班级群聊与投递记录。消息提交后由现有数据库触发器通知在线成员。 */
@Service
@Transactional
public class ClassNotificationService {
    private final JdbcTemplate db;
    private final ClassChatService chat;
    private final DeliveryLogService log;

    public ClassNotificationService(JdbcTemplate db, ClassChatService chat, DeliveryLogService log) {
        this.db = db;
        this.chat = chat;
        this.log = log;
    }

    // 后台任务没有登录会话，重新根据活动、所属组织和创建者确定发送身份。
    public Map<String,Object> activity(String id, String room, String content, String kind, String key) {
        String sender = db.queryForObject("""
                SELECT u.id FROM activities a JOIN accounts u ON u.username=a.user_id
                JOIN activity_classes ac ON ac.activity_id=a.id
                JOIN class_organizations co ON co.class_id=ac.class_id AND co.organization_id=ac.organization_id
                WHERE a.id=? AND ac.class_id=?
                """, String.class, id, room);
        String sequence = write(room, sender, content, "activity:" + key);
        log.record(id, "chat:" + key, kind, room, content, "sent", sequence, null);
        return Map.of("id", sequence, "status", "sent");
    }

    // 作业卡片仅携带作业标识，点击后由原作业接口校验访问范围和提交权限。
    public Map<String,Object> todo(String id, String room, String content, String kind, String key) {
        String sender = db.queryForObject("SELECT creator_id FROM todos WHERE id=? AND class_id=?", String.class, id, room);
        String sequence = write(room, sender, content, "todo:" + id + ":" + key);
        log.todo(id, "chat:" + key, kind, content, "sent", sequence, null);
        return Map.of("id", sequence, "status", "sent");
    }

    public Map<String,Object> notice(String room, String sender, String content, String key) {
        return Map.of("id", write(room, sender, content, key));
    }

    private String write(String room, String sender, String content, String key) {
        // 成员被移出管理角色后，即使还有旧定时任务也不能代其发群消息。
        if (!Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM class_organizations c
                JOIN organization_members m ON m.organization_id=c.organization_id
                JOIN accounts a ON a.id=m.account_id
                WHERE c.class_id=? AND a.id=? AND a.status='active' AND a.role='manager'
                  AND m.role IN ('owner','manager'))
                """, Boolean.class, room, sender))) throw ApiException.forbidden("无权通知此班级");

        // 普通聊天客户端的标识不允许冒号。保留专用前缀，避免普通文本伪装成作业卡片。
        String prefix = key.startsWith("todo:") ? key.substring(0, key.indexOf(':', 5) + 1) : "notice:";
        String token = AuthService.sha256(key).substring(0, 24);
        // 单条群消息上限为 1000 字符，超长正文按 Unicode 码点分段，避免切断表情。
        int part = 0;
        String first = null;
        for (int start = 0; start < content.length();) {
            int end = content.offsetByCodePoints(start, Math.min(1000, content.codePointCount(start, content.length())));
            String clientId = (part == 0 ? prefix : "more:") + token + ":" + part++;
            var message = chat.store(room, sender, clientId, content.substring(start, end));
            if (first == null) first = String.valueOf(message.get("sequence"));
            start = end;
        }
        if (first == null) throw ApiException.badRequest("通知内容不能为空");
        return first;
    }
}
