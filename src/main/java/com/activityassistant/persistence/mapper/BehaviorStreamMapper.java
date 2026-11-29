package com.activityassistant.persistence.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@Mapper
public interface BehaviorStreamMapper {
    @Select("SELECT pg_try_advisory_xact_lock(18490117)")
    boolean tryPublisherLock();

    @Select("""
            SELECT account_id, event_id::text, category, event_type, duration_ms,
                   floor(extract(epoch FROM occurred_at) * 1000)::bigint AS event_time_ms
            FROM behavior_events
            WHERE published_to_stream_at IS NULL
            ORDER BY occurred_at, account_id, event_id
            LIMIT 100
            """)
    List<Map<String, Object>> unpublished();

    @Update("""
            UPDATE behavior_events SET published_to_stream_at = CURRENT_TIMESTAMP
            WHERE account_id = #{accountId} AND event_id = CAST(#{eventId} AS uuid)
            """)
    void acknowledge(@Param("accountId") String accountId, @Param("eventId") String eventId);

    record Window(String accountId, String category, LocalDateTime windowStart,
                  long views, long dwellMs, long shareClicks, long score) {}

    @Insert("""
            INSERT INTO flink_interest_windows(account_id, category, window_start, view_count, dwell_ms, share_clicks, score)
            SELECT id, #{category}, #{windowStart}, #{views}, #{dwellMs}, #{shareClicks}, #{score}
            FROM accounts WHERE id = #{accountId}
            ON CONFLICT (account_id, category, window_start) DO UPDATE SET
                view_count = EXCLUDED.view_count, dwell_ms = EXCLUDED.dwell_ms,
                share_clicks = EXCLUDED.share_clicks, score = EXCLUDED.score
            """)
    void saveWindow(Window window);
}
