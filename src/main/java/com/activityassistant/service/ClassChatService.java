// 校验班级群聊访问权限，读取游标分页，并在事务中保存消息。

package com.activityassistant.service;

import com.activityassistant.mapper.ClassChatMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class ClassChatService {
    private final ClassChatMapper chat;

    public ClassChatService(ClassChatMapper chat) {
        this.chat = chat;
    }

    public List<Map<String, Object>> rooms(AccountPrincipal account) {
        return chat.rooms(account.id(), account.isManager());
    }

    public boolean canEnter(String classId, AccountPrincipal account) {
        return chat.canEnter(classId, account.id(), account.isManager());
    }

    public List<Map<String, Object>> messages(String classId, AccountPrincipal account, Long after, Long before) {
        requireAccess(classId, account);
        if ((after != null && after < 0) || (before != null && before <= 0) || (after != null && before != null)) {
            throw ApiException.badRequest("无效的消息位置");
        }
        // after 用于增量同步。最新页与向前翻页由 SQL 按降序取数，再反转为阅读顺序。
        if (after != null) return chat.after(classId, after);
        var latest = before == null ? chat.latest(classId) : chat.before(classId, before);
        return latest.reversed();
    }

    // 锁班级、查重、生成序号和保存消息在同一个事务中提交。
    @Transactional
    public Map<String, Object> send(String classId, AccountPrincipal account, String clientId, String body) {
        requireAccess(classId, account);
        return store(classId, account.id(), clientId, body.strip());
    }

    // 用户发言与后台通知共用锁和序号。调用方先验证身份并开启事务。
    Map<String,Object> store(String classId, String sender, String clientId, String body) {
        // 锁定班级行，确保并发发送时顺序号唯一，也能识别同一条消息的重试。
        if (chat.lockClass(classId) == null) throw ApiException.notFound("班级不存在");
        var existing = chat.byClientId(classId, sender, clientId);
        if (existing != null) return existing;
        long sequence = chat.nextSequence(classId);
        chat.insertMessage(classId, sequence, sender, clientId, body, Instant.now().toString());
        return chat.bySequence(classId, sequence);
    }

    private void requireAccess(String classId, AccountPrincipal account) {
        if (!canEnter(classId, account)) throw ApiException.forbidden("你没有权限进入该班级群聊");
    }

    public record MessagesChanged(String classId) {}
}
