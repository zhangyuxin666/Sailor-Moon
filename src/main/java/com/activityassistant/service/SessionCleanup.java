package com.activityassistant.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;

// 定时回收数据库中过期的会话摘要。每次请求本身就会检查过期时间，清理任务延迟不延长登录有效期。
@Component
public class SessionCleanup {
    private final JdbcTemplate db;

    // 注入业务数据库连接，清理的是 auth_sessions 表中的行。
    public SessionCleanup(JdbcTemplate db) {
        this.db = db;
    }

    // 首次延迟一分钟，上一轮结束十分钟后再执行，避免同一任务持续占用连接。
    @Scheduled(fixedDelay = 600000, initialDelay = 60000)
    public void removeExpired() {
        // 按过期时间优先取最旧的 2000 条。FOR UPDATE 锁定本批记录，SKIP LOCKED 让其他节点跳过这批行。
        db.update("""
                delete from auth_sessions where token_hash in (
                    select token_hash from auth_sessions where expires_at <= ?
                    order by expires_at limit 2000 for update skip locked)
                """,LocalDateTime.now().toString());
    }
}
