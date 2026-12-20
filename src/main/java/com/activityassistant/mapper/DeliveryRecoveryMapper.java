// 保留活动提醒的权限校验与失败重试，避免重复创建提醒。
package com.activityassistant.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Map;
import java.util.Optional;

@Mapper
public interface DeliveryRecoveryMapper {
    @Select("""
            SELECT * FROM reminders
            WHERE id=#{reminderId} AND activity_id=#{activityId}
            """)
    Map<String, Object> findReminderRow(@Param("reminderId") String reminderId, @Param("activityId") String activityId);

    default Optional<Map<String, Object>> findReminder(String reminderId, String activityId) {
        return Optional.ofNullable(findReminderRow(reminderId, activityId));
    }

    @Update("""
            UPDATE background_jobs
            SET status='queued',attempts=0,error=NULL,finished_at=NULL,next_attempt_at=NULL,locked_by=NULL,lease_until=NULL,lease_version=lease_version+1
            WHERE kind='reminder' AND ref_id=#{reminderId} AND status='failed'
            """)
    int requeueReminderJob(@Param("reminderId") String reminderId);

    @Update("""
            UPDATE reminders
            SET status='scheduled',error=NULL
            WHERE id=#{reminderId}
            """)
    int scheduleReminder(@Param("reminderId") String reminderId);
}
