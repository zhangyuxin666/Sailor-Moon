package com.activityassistant.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.LocalDateTime;

@Component
public class SessionCleanup {
    private final JdbcTemplate db;

    public SessionCleanup(JdbcTemplate db) {
        this.db = db;
    }

    @Scheduled(fixedDelay = 600000, initialDelay = 60000)
    public void removeExpired() {
        db.update("""
                delete from auth_sessions where token_hash in (
                    select token_hash from auth_sessions where expires_at <= ?
                    order by expires_at limit 2000 for update skip locked)
                """,LocalDateTime.now().toString());
    }
}
