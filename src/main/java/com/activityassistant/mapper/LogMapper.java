package com.activityassistant.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** Persistence for request, exception, login, audit, and behaviour observability data. */
@Mapper
public interface LogMapper {
    // 与 AuthMapper.findOrganizationRow 一样按最早加入的组织归档。
    // 标量子查询未匹配时返回 NULL，匿名请求和未加入组织的账号也要写入日志。
    @Insert("""
            INSERT INTO operation_logs
                (trace_id, organization_id, account_id, username, ip_address, http_method,
                 endpoint, query_text, action, resource_type, resource_id, status_code,
                 success, duration_ms, user_agent)
            VALUES
                (#{traceId}, (SELECT organization_id FROM organization_members
                              WHERE account_id=#{accountId} ORDER BY created_at LIMIT 1),
                 #{accountId}, #{username}, #{ipAddress}, #{method},
                 #{endpoint}, #{queryText}, #{action}, #{resourceType}, #{resourceId}, #{statusCode},
                 #{success}, #{durationMs}, #{userAgent})
            """)
    int insertOperation(@Param("traceId") String traceId,
                        @Param("accountId") String accountId,
                        @Param("username") String username,
                        @Param("ipAddress") String ipAddress,
                        @Param("method") String method,
                        @Param("endpoint") String endpoint,
                        @Param("queryText") String queryText,
                        @Param("action") String action,
                        @Param("resourceType") String resourceType,
                        @Param("resourceId") String resourceId,
                        @Param("statusCode") int statusCode,
                        @Param("success") boolean success,
                        @Param("durationMs") int durationMs,
                        @Param("userAgent") String userAgent);

    @Insert("""
            INSERT INTO error_logs
                (trace_id, organization_id, account_id, username, ip_address, http_method,
                 endpoint, status_code, severity, error_code, user_message, technical_message,
                 exception_type, stack_trace)
            VALUES
                (#{traceId}, #{organizationId}, #{accountId}, #{username}, #{ipAddress}, #{method},
                 #{endpoint}, #{statusCode}, #{severity}, #{errorCode}, #{userMessage},
                 #{technicalMessage}, #{exceptionType}, #{stackTrace})
            """)
    int insertError(@Param("traceId") String traceId,
                    @Param("organizationId") String organizationId,
                    @Param("accountId") String accountId,
                    @Param("username") String username,
                    @Param("ipAddress") String ipAddress,
                    @Param("method") String method,
                    @Param("endpoint") String endpoint,
                    @Param("statusCode") int statusCode,
                    @Param("severity") String severity,
                    @Param("errorCode") String errorCode,
                    @Param("userMessage") String userMessage,
                    @Param("technicalMessage") String technicalMessage,
                    @Param("exceptionType") String exceptionType,
                    @Param("stackTrace") String stackTrace);

    @Insert("""
            INSERT INTO login_logs
                (trace_id, organization_id, account_id, username, ip_address, user_agent,
                 success, failure_reason)
            VALUES
                (#{traceId}, #{organizationId}, #{accountId}, #{username}, #{ipAddress},
                 #{userAgent}, #{success}, #{failureReason})
            """)
    int insertLogin(@Param("traceId") String traceId,
                    @Param("organizationId") String organizationId,
                    @Param("accountId") String accountId,
                    @Param("username") String username,
                    @Param("ipAddress") String ipAddress,
                    @Param("userAgent") String userAgent,
                    @Param("success") boolean success,
                    @Param("failureReason") String failureReason);

    @Select("""
            SELECT
                (SELECT count(*) FROM operation_logs
                 WHERE organization_id=#{organizationId}
                   AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')) AS operations,
                (SELECT count(*) FROM operation_logs
                 WHERE organization_id=#{organizationId} AND NOT success
                   AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')) AS failed_operations,
                (SELECT count(DISTINCT COALESCE(account_id, username)) FROM operation_logs
                 WHERE organization_id=#{organizationId}
                   AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')) AS active_users,
                (SELECT count(*) FROM error_logs
                 WHERE organization_id=#{organizationId}
                   AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')) AS errors,
                (SELECT count(*) FROM error_logs
                 WHERE organization_id=#{organizationId} AND severity='ERROR'
                   AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')) AS server_errors,
                (SELECT count(*) FROM login_logs
                 WHERE organization_id=#{organizationId}
                   AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')) AS logins,
                (SELECT count(*) FROM login_logs
                 WHERE organization_id=#{organizationId} AND NOT success
                   AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')) AS failed_logins,
                (SELECT count(*) FROM behavior_events e
                 WHERE EXISTS (
                     SELECT 1 FROM activity_classes ac
                     WHERE ac.activity_id=e.activity_id AND ac.organization_id=#{organizationId}
                 ) AND e.occurred_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')) AS behavior_events,
                (SELECT count(*) FROM audit_logs
                 WHERE organization_id=#{organizationId}) AS audit_records
            """)
    Map<String, Object> summary(@Param("organizationId") String organizationId,
                                @Param("days") int days);

    @Select("""
            SELECT trace_id, account_id, username, ip_address, http_method, endpoint,
                   query_text, action, resource_type, resource_id, status_code, success,
                   duration_ms, created_at
            FROM operation_logs
            WHERE organization_id=#{organizationId}
              AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')
              AND (#{query}='' OR trace_id ILIKE concat('%',#{query},'%')
                   OR endpoint ILIKE concat('%',#{query},'%')
                   OR action ILIKE concat('%',#{query},'%')
                   OR COALESCE(username,'') ILIKE concat('%',#{query},'%')
                   OR COALESCE(resource_id,'') ILIKE concat('%',#{query},'%'))
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> operations(@Param("organizationId") String organizationId,
                                         @Param("days") int days,
                                         @Param("query") String query,
                                         @Param("limit") int limit);

    @Select("""
            SELECT trace_id, account_id, username, ip_address, http_method, endpoint,
                   status_code, severity, error_code, user_message, technical_message,
                   exception_type, stack_trace, created_at
            FROM error_logs
            WHERE organization_id=#{organizationId}
              AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')
              AND (#{query}='' OR trace_id ILIKE concat('%',#{query},'%')
                   OR endpoint ILIKE concat('%',#{query},'%')
                   OR error_code ILIKE concat('%',#{query},'%')
                   OR user_message ILIKE concat('%',#{query},'%'))
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> errors(@Param("organizationId") String organizationId,
                                     @Param("days") int days,
                                     @Param("query") String query,
                                     @Param("limit") int limit);

    @Select("""
            SELECT trace_id, account_id, username, ip_address, user_agent, success,
                   failure_reason, created_at
            FROM login_logs
            WHERE organization_id=#{organizationId}
              AND created_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')
              AND (#{query}='' OR trace_id ILIKE concat('%',#{query},'%')
                   OR username ILIKE concat('%',#{query},'%')
                   OR COALESCE(ip_address,'') ILIKE concat('%',#{query},'%'))
            ORDER BY created_at DESC, id DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> logins(@Param("organizationId") String organizationId,
                                     @Param("days") int days,
                                     @Param("query") String query,
                                     @Param("limit") int limit);

    @Select("""
            SELECT id, trace_id, account_id, action, resource_type, resource_id,
                   detail_json, ip_address, created_at
            FROM audit_logs
            WHERE organization_id=#{organizationId}
              AND (#{query}='' OR COALESCE(trace_id,'') ILIKE concat('%',#{query},'%')
                   OR action ILIKE concat('%',#{query},'%')
                   OR COALESCE(resource_type,'') ILIKE concat('%',#{query},'%')
                   OR COALESCE(resource_id,'') ILIKE concat('%',#{query},'%'))
            ORDER BY created_at DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> audits(@Param("organizationId") String organizationId,
                                     @Param("query") String query,
                                     @Param("limit") int limit);

    @Select("""
            SELECT e.account_id, a.display_name, a.username, e.activity_id, act.title,
                   e.event_type, e.category, e.duration_ms, e.occurred_at
            FROM behavior_events e
            JOIN accounts a ON a.id=e.account_id
            JOIN activities act ON act.id=e.activity_id
            WHERE e.occurred_at>=CURRENT_TIMESTAMP-(CAST(#{days} AS integer)*INTERVAL '1 day')
              AND EXISTS (
                  SELECT 1 FROM activity_classes ac
                  WHERE ac.activity_id=e.activity_id AND ac.organization_id=#{organizationId}
              )
            ORDER BY e.occurred_at DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> behaviorEvents(@Param("organizationId") String organizationId,
                                              @Param("days") int days,
                                              @Param("limit") int limit);

    @Select("""
            SELECT a.display_name, a.username, f.category, f.views, f.dwell_ms,
                   f.share_clicks, f.score
            FROM user_interest_features f
            JOIN accounts a ON a.id=f.account_id
            JOIN organization_members om ON om.account_id=a.id
            WHERE om.organization_id=#{organizationId}
            ORDER BY f.score DESC, a.display_name, f.category
            LIMIT #{limit}
            """)
    List<Map<String, Object>> interests(@Param("organizationId") String organizationId,
                                        @Param("limit") int limit);
}
