// 活动、任务、提醒、表单等活动基础 SQL。

package com.activityassistant.mapper;

import com.activityassistant.entity.Activity;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Mapper
public interface ActivityMapper {
    @Select("""
            SELECT c.public_code, c.public_revision::text AS revision, d.label AS default_label
            FROM activity_classes c
            LEFT JOIN workspace_dictionary d ON d.organization_id=c.organization_id AND d.code='ready' AND d.enabled
            WHERE c.activity_id=#{id}
            """)
    Map<String,Object> publicStatus(String id);

    @Select("""
            SELECT d.code,d.label,d.version::text AS version FROM activity_classes c
            JOIN selectable_activity_status d ON d.organization_id=c.organization_id
            WHERE c.activity_id=#{id} ORDER BY d.label,d.code
            """)
    List<Map<String,Object>> statusOptions(String id);

    @Select("""
            SELECT a.status,c.organization_id FROM activities a JOIN activity_classes c ON c.activity_id=a.id
            JOIN organization_members m ON m.organization_id=c.organization_id
            WHERE a.id=#{id} AND a.user_id=#{username} AND m.account_id=#{account}
              AND m.role IN ('owner','manager') FOR UPDATE OF a
            """)
    Map<String,Object> lockManagedStatus(@Param("id") String id, @Param("username") String username, @Param("account") String account);

    @Select("""
            SELECT d.code FROM selectable_activity_status d JOIN activity_classes c ON c.organization_id=d.organization_id
            WHERE c.activity_id=#{id} AND d.code=#{code} AND d.version::text=#{version} FOR SHARE OF d
            """)
    String lockOption(@Param("id") String id, @Param("code") String code, @Param("version") String version);

    @Update("""
            UPDATE activity_classes SET public_code=#{code,jdbcType=VARCHAR}
            WHERE activity_id=#{id} AND public_revision::text=#{revision}
            """)
    int setPublicStatus(@Param("id") String id, @Param("code") String code, @Param("revision") String revision);

    @Select(ActivityStatusSql.BY_ID)
    String statusLabel(@Param("id") String id, @Param("status") String status);

    @Insert("""
            INSERT INTO activities (id, user_id, title, raw_input, status, created_at)
            VALUES (#{id}, #{username}, #{title}, #{input}, 'queued', #{now})
            """)
    void insertActivity(@Param("id") String id, @Param("username") String username, @Param("title") String title, @Param("input") String input, @Param("now") String now);

    @Select("""
            SELECT co.organization_id
            FROM classes c JOIN class_organizations co ON co.class_id=c.id
            WHERE c.id=#{classId}
            """)
    Map<String, Object> findClassRow(@Param("classId") String classId);

    default Optional<Map<String, Object>> findClass(String classId) {
        return Optional.ofNullable(findClassRow(classId));
    }

    @Insert("""
            INSERT INTO activity_classes (activity_id, class_id, organization_id)
            VALUES (#{id}, #{classId}, #{organizationId})
            """)
    void linkClass(@Param("id") String id, @Param("classId") String classId, @Param("organizationId") Object organizationId);

    @Insert("""
            INSERT INTO activity_workflows (activity_id, config_json)
            VALUES (#{id}, #{config})
            """)
    void insertWorkflow(@Param("id") String id, @Param("config") String config);

    @Select("""
            SELECT DISTINCT a.*, ac.class_id,
            """ + ActivityStatusSql.LABEL + """
            FROM activities a JOIN activity_classes ac ON ac.activity_id=a.id JOIN class_organizations co ON co.class_id=ac.class_id JOIN organization_members om ON om.organization_id=co.organization_id
            WHERE om.account_id=#{accountId} AND om.role IN ('owner','manager') AND a.user_id=#{username}
            ORDER BY a.created_at DESC
            """)
    List<Map<String, Object>> listManaged(@Param("accountId") String accountId, @Param("username") String username);

    @Select("""
            SELECT DISTINCT a.id, a.title, a.status, a.created_at,
            """ + ActivityStatusSql.LABEL + """
            FROM activities a JOIN tasks t ON t.activity_id=a.id JOIN activity_task_assignees ata ON ata.task_id=t.id
            WHERE ata.account_id=#{accountId}
            ORDER BY a.created_at DESC
            """)
    List<Map<String, Object>> listAssigned(@Param("accountId") String accountId);

    @Select("""
            SELECT user_id
            FROM activities
            WHERE id=#{activityId}
            """)
    Map<String, Object> findOwnerRow(@Param("activityId") String activityId);

    default Optional<Map<String, Object>> findOwner(String activityId) {
        return Optional.ofNullable(findOwnerRow(activityId));
    }

    @Select("""
            SELECT id, user_id, title, raw_input, plan_json, status, created_at, version, cancelled_at, cancel_reason
            FROM activities
            WHERE id=#{activityId}
            """)
    Activity findActivity(@Param("activityId") String activityId);

    @Select("""
            SELECT *
            FROM forms
            WHERE activity_id=#{activityId}
            """)
    List<Map<String, Object>> listForms(@Param("activityId") String activityId);

    @Select("""
            SELECT *
            FROM reminders
            WHERE activity_id=#{activityId}
            """)
    List<Map<String, Object>> listReminders(@Param("activityId") String activityId);

    @Select("""
            SELECT *
            FROM steps
            WHERE activity_id=#{activityId}
            ORDER BY id
            """)
    List<Map<String, Object>> listSteps(@Param("activityId") String activityId);

    @Select("""
            SELECT 1
            FROM activity_classes
            WHERE activity_id=#{activityId}
            """)
    Map<String, Object> findChannelRow(@Param("activityId") String activityId);

    default Optional<Map<String, Object>> findChannel(String activityId) {
        return Optional.ofNullable(findChannelRow(activityId));
    }

    @Select("""
            SELECT *
            FROM delivery_events
            WHERE activity_id=#{activityId}
            ORDER BY created_at DESC
            """)
    List<Map<String, Object>> listDeliveries(@Param("activityId") String activityId);

    @Select("""
            SELECT activity_id
            FROM reminders
            WHERE id=#{reminderId}
            """)
    Map<String, Object> findReminderActivityRow(@Param("reminderId") String reminderId);

    default Optional<Map<String, Object>> findReminderActivity(String reminderId) {
        return Optional.ofNullable(findReminderActivityRow(reminderId));
    }

    @Select("""
            SELECT status
            FROM reminders
            WHERE id=#{reminderId} FOR UPDATE
            """)
    Map<String, Object> lockReminder(@Param("reminderId") String reminderId);

    @Update("""
            UPDATE reminders
            SET status='cancelled'
            WHERE id=#{reminderId}
            """)
    void cancelReminder(@Param("reminderId") String reminderId);

    @Update("""
            UPDATE background_jobs
            SET status='failed',error='提醒已取消',locked_by=NULL,lease_until=NULL,lease_version=lease_version+1
            WHERE kind='reminder' AND ref_id=#{reminderId} AND status IN ('queued','running')
            """)
    void cancelReminderJob(@Param("reminderId") String reminderId);

    @Select("""
            SELECT class_id
            FROM activity_classes
            WHERE activity_id=#{activityId}
            """)
    Map<String, Object> findChannelGroupRow(@Param("activityId") String activityId);

    default Optional<Map<String, Object>> findChannelGroup(String activityId) {
        return Optional.ofNullable(findChannelGroupRow(activityId));
    }
}
