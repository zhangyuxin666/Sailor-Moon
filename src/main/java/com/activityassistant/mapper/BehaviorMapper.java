// 记录行为事件、查询本地兴趣画像和保存推荐相关 SQL。

package com.activityassistant.mapper;

import org.apache.ibatis.annotations.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Mapper
public interface BehaviorMapper {
    // 发现页仅返回活动展示字段，不暴露计划中的分工、联系方式或管理配置。
    String DISCOVERY_COLUMNS = """
            a.id, a.title, a.status, a.created_at,
            (SELECT code FROM activity_public_status WHERE activity_id=a.id) AS public_status,
            """ + ActivityStatusSql.LABEL + """
            ,
            a.plan_json::jsonb ->> 'description' AS description,
            a.plan_json::jsonb ->> 'event_time' AS event_time,
            a.plan_json::jsonb ->> 'location' AS location,
            """;
    String VISIBLE = """
            (a.user_id = u.username OR EXISTS (
                SELECT 1 FROM activity_classes ac
                JOIN class_organizations co ON co.class_id = ac.class_id AND co.organization_id = ac.organization_id
                JOIN class_members cm ON cm.class_id = ac.class_id AND cm.account_id = u.id
                JOIN organization_members om ON om.organization_id = co.organization_id AND om.account_id = u.id
                WHERE ac.activity_id = a.id
            ))
            """;
    // 通过标题关键词识别活动类别，用于兴趣画像聚合。
    String CATEGORY = """
            CASE WHEN lower(a.title) ~ '技术|编程|人工智能|ai' THEN 'technology'
                 WHEN a.title ~ '运动|体育|篮球|足球' THEN 'sports'
                 WHEN a.title ~ '音乐|艺术|文化|绘画' THEN 'culture'
                 ELSE 'general' END
            """;

    // 普通模式读应用特征，流模式汇总最近七天已结算窗口。
    String FEATURE_SCORES = """
            WITH feature_scores AS (
                SELECT account_id, category, views, dwell_ms, share_clicks, score
                FROM user_interest_features WHERE NOT #{stream}
                UNION ALL
                SELECT account_id, category, sum(view_count)::bigint, sum(dwell_ms)::bigint,
                       sum(share_clicks)::bigint, sum(score)::bigint
                FROM flink_interest_windows
                WHERE #{stream} AND window_start >= (CURRENT_TIMESTAMP AT TIME ZONE 'UTC') - INTERVAL '7 days'
                GROUP BY account_id, category
            )
            """;

    @Select("SELECT " + CATEGORY + " FROM activities a JOIN accounts u ON u.id = #{accountId}"
            + " WHERE a.id = #{activityId} AND u.status = 'active' AND " + VISIBLE)
    String visibleCategory(@Param("accountId") String accountId, @Param("activityId") String activityId);

    @Select("SELECT " + DISCOVERY_COLUMNS + CATEGORY + " AS category FROM activities a JOIN accounts u ON u.id=#{accountId} "
            + "WHERE u.status='active' AND a.status IN ('ready','finished') AND " + VISIBLE
            + " ORDER BY CASE WHEN a.status='ready' THEN 0 ELSE 1 END, a.created_at DESC, a.id LIMIT 200")
    List<Map<String, Object>> discoveryActivities(@Param("accountId") String accountId);

    @Select("SELECT " + DISCOVERY_COLUMNS + CATEGORY + " AS category FROM activities a JOIN accounts u ON u.id=#{accountId} "
            + "WHERE u.status='active' AND a.id=#{activityId} AND a.status IN ('ready','finished','cancelled') AND " + VISIBLE)
    Map<String, Object> discoveryActivity(@Param("accountId") String accountId, @Param("activityId") String activityId);

    // 原始明细可用于重算，唯一约束避免相同事件重复写入。
    @Insert("""
            INSERT INTO behavior_events (account_id, event_id, activity_id, event_type, category, duration_ms)
            VALUES (#{accountId}, CAST(#{eventId} AS uuid), #{activityId}, #{type}, #{category}, #{duration})
            ON CONFLICT DO NOTHING
            """)
    int record(@Param("accountId") String accountId, @Param("eventId") String eventId,
               @Param("activityId") String activityId, @Param("type") String type,
               @Param("category") String category, @Param("duration") int duration);

    // 按用户和类别原子累加，避免并发更新相互覆盖。
    @Insert("""
            INSERT INTO user_interest_features (account_id, category, views, dwell_ms, share_clicks, score)
            VALUES (#{accountId}, #{category}, #{views}, #{duration}, #{shares}, #{score})
            ON CONFLICT (account_id, category) DO UPDATE SET
               views = user_interest_features.views + EXCLUDED.views,
               dwell_ms = user_interest_features.dwell_ms + EXCLUDED.dwell_ms,
               share_clicks = user_interest_features.share_clicks + EXCLUDED.share_clicks,
               score = user_interest_features.score + EXCLUDED.score
            """)
    void aggregate(@Param("accountId") String accountId, @Param("category") String category,
                   @Param("views") int views, @Param("duration") int duration,
                   @Param("shares") int shares, @Param("score") int score);

    @Select(FEATURE_SCORES + "SELECT category, views, dwell_ms, share_clicks, score FROM feature_scores "
            + "WHERE account_id = #{accountId} ORDER BY score DESC, category")
    List<Map<String, Object>> features(@Param("accountId") String accountId, @Param("stream") boolean stream);

    @Select("SELECT pg_try_advisory_xact_lock(18490115)")
    boolean tryRecommendationLock();

    @Delete("DELETE FROM daily_activity_recommendations WHERE recommendation_date = #{date}")
    void clearRecommendations(@Param("date") LocalDate date);

    @Insert(FEATURE_SCORES + """
            INSERT INTO daily_activity_recommendations (account_id, activity_id, recommendation_date, score)
            SELECT account_id, activity_id, #{date}, score FROM (
              SELECT u.id AS account_id, a.id AS activity_id, f.score,
                     row_number() OVER (PARTITION BY u.id ORDER BY f.score DESC, a.created_at DESC, a.id) AS rank
              FROM feature_scores f JOIN accounts u ON u.id = f.account_id
              JOIN activities a ON f.category = (
            """ + CATEGORY + """
              )
              WHERE u.status = 'active' AND a.status = 'ready' AND f.score > 0 AND
            """ + VISIBLE + """
            ) candidates WHERE rank <= 5
            ON CONFLICT DO NOTHING
            """)
    int generate(@Param("date") LocalDate date, @Param("stream") boolean stream);

    @Select("""
            SELECT a.id, a.title, r.score, r.recommendation_date
            FROM daily_activity_recommendations r JOIN activities a ON a.id = r.activity_id
            JOIN accounts u ON u.id = r.account_id
            WHERE r.account_id = #{accountId} AND r.recommendation_date = #{date}
              AND a.status = 'ready' AND
            """ + VISIBLE + " ORDER BY r.score DESC, a.created_at DESC, a.id")
    List<Map<String, Object>> recommendations(@Param("accountId") String accountId, @Param("date") LocalDate date);

    @Select(FEATURE_SCORES + """
            SELECT a.id, a.title, COALESCE(f.score, 0) AS score
            FROM activities a JOIN accounts u ON u.id = #{accountId}
            LEFT JOIN feature_scores f ON f.account_id = u.id AND f.category = (
            """ + CATEGORY + """
            )
            WHERE u.status = 'active' AND a.status = 'ready' AND
            """ + VISIBLE + " ORDER BY score DESC, a.created_at DESC, a.id LIMIT 5")
    List<Map<String, Object>> previewRecommendations(@Param("accountId") String accountId, @Param("stream") boolean stream);

    /** 画像对账任务：最近 10 分钟产生过行为事件的账号。 */
    @Select("SELECT DISTINCT account_id FROM behavior_events WHERE occurred_at >= CURRENT_TIMESTAMP - INTERVAL '10 minutes'")
    List<String> recentlyActiveAccounts();

    /** 画像对账任务的多实例互斥：事务级 advisory lock，事务结束自动释放。 */
    @Select("SELECT pg_try_advisory_xact_lock(18490119)")
    boolean tryRecomputeLock();

    @Delete("DELETE FROM user_interest_features WHERE account_id = #{accountId}")
    void resetFeatures(@Param("accountId") String accountId);

    /** 用近 30 天原始事件整份重算某个账号的画像（与请求内增量的口径保持一致）。 */
    @Select("""
            SELECT category,
                   count(*) FILTER (WHERE event_type = 'view')::bigint AS views,
                   COALESCE(sum(duration_ms) FILTER (WHERE event_type = 'dwell'), 0)::bigint AS dwell_ms,
                   count(*) FILTER (WHERE event_type = 'share_clicked')::bigint AS share_clicks,
                   COALESCE(sum(CASE event_type
                       WHEN 'view' THEN 1
                       WHEN 'click' THEN 1
                       WHEN 'dwell' THEN CASE WHEN duration_ms >= 30000 THEN 2 ELSE 0 END
                       WHEN 'share_clicked' THEN 3
                       WHEN 'like' THEN 3
                       WHEN 'like_removed' THEN -3
                       WHEN 'favorite' THEN 5
                       WHEN 'favorite_removed' THEN -5
                       ELSE 0 END), 0)::bigint AS score
            FROM behavior_events
            WHERE account_id = #{accountId} AND occurred_at >= CURRENT_TIMESTAMP - INTERVAL '30 days'
            GROUP BY category
            """)
    List<Map<String, Object>> recomputeFeatures(@Param("accountId") String accountId);

    @Insert("""
            INSERT INTO user_interest_features (account_id, category, views, dwell_ms, share_clicks, score)
            VALUES (#{accountId}, #{category}, #{views}, #{dwellMs}, #{shareClicks}, #{score})
            ON CONFLICT (account_id, category) DO UPDATE SET
               views = EXCLUDED.views, dwell_ms = EXCLUDED.dwell_ms,
               share_clicks = EXCLUDED.share_clicks, score = EXCLUDED.score
            """)
    void overwriteFeatures(@Param("accountId") String accountId, @Param("category") String category,
                           @Param("views") int views, @Param("dwellMs") int dwellMs,
                           @Param("shareClicks") int shareClicks, @Param("score") int score);
}
