package com.activityassistant.mapper;

import com.activityassistant.entity.NewRegistration;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface RegistrationMapper {
    @Select(value = """
            INSERT INTO registrations
                (form_id, name, contact, extra_json, created_at, identity_key, request_id, cancel_token_hash)
            VALUES (#{formId}, #{name}, #{contact}, #{extraJson}, #{createdAt},
                    #{identityKey}, #{requestId}, #{cancelTokenHash})
            RETURNING id
            """, affectData = true)
    @Options(useCache = false, flushCache = Options.FlushCachePolicy.TRUE)
    long insert(NewRegistration registration);

    @Select("""
            SELECT activity_id
            FROM forms
            WHERE id=#{id}
            """)
    Map<String, Object> findFormActivityRow(@Param("id") String id);

    default Optional<Map<String, Object>> findFormActivity(String id) {
        return Optional.ofNullable(findFormActivityRow(id));
    }

    @Select("""
            SELECT *
            FROM forms
            WHERE id=#{id} FOR UPDATE
            """)
    Map<String, Object> lockFormRow(@Param("id") Object id);

    default Optional<Map<String, Object>> lockForm(Object id) {
        return Optional.ofNullable(lockFormRow(id));
    }

    @Select("""
            SELECT COUNT(*) AS count
            FROM registrations
            WHERE form_id=#{id} AND status='active'
            """)
    long countActive(@Param("id") String id);

    @Select("""
            SELECT *
            FROM registrations
            WHERE form_id=#{formId} AND request_id=#{requestId}
            """)
    Map<String, Object> findReplayRow(@Param("formId") String formId, @Param("requestId") String requestId);

    default Optional<Map<String, Object>> findReplay(String formId, String requestId) {
        return Optional.ofNullable(findReplayRow(formId, requestId));
    }

    // 已提交回执及其表单字段来自同一快照。未命中时必须在锁内用 findReplay 再查一次。
    @Select("""
            SELECT r.id,r.name,r.contact,r.extra_json,r.status,r.cancel_token_hash,
                   f.fields_json,f.activity_id
            FROM registrations r JOIN forms f ON f.id=r.form_id JOIN activities a ON a.id=f.activity_id
            WHERE r.form_id=#{formId} AND r.request_id=#{requestId}
            """)
    Map<String, Object> committedReceiptRow(@Param("formId") String formId, @Param("requestId") String requestId);

    default Optional<Map<String, Object>> committedReceipt(String formId, String requestId) {
        return Optional.ofNullable(committedReceiptRow(formId, requestId));
    }

    // 分开匹配散列和历史空值，允许两支各自使用部分索引，只做一次数据库往返。
    @Select("""
            SELECT identity_key,name,contact
            FROM registrations
            WHERE form_id=#{formId} AND status='active' AND identity_key=#{identity}
            UNION ALL
            SELECT identity_key,name,contact
            FROM registrations
            WHERE form_id=#{formId} AND status='active' AND identity_key IS NULL
            """)
    List<Map<String, Object>> listIdentityCandidates(@Param("formId") String formId, @Param("identity") String identity);

    @Select("""
            SELECT *
            FROM registrations
            WHERE id=#{id} AND form_id=#{formId} FOR UPDATE
            """)
    Map<String, Object> lockRegistrationRow(@Param("id") long id, @Param("formId") String formId);

    default Optional<Map<String, Object>> lockRegistration(long id, String formId) {
        return Optional.ofNullable(lockRegistrationRow(id, formId));
    }

    @Update("""
            UPDATE registrations
            SET status='cancelled',cancelled_at=#{now}
            WHERE id=#{id}
            """)
    void cancelRegistration(@Param("now") String now, @Param("id") long id);

    @Select("""
            SELECT id,status,cancel_token_hash
            FROM registrations
            WHERE id=#{id} AND form_id=#{formId}
            """)
    Map<String, Object> findReceiptRow(@Param("id") long id, @Param("formId") String formId);

    default Optional<Map<String, Object>> findReceipt(long id, String formId) {
        return Optional.ofNullable(findReceiptRow(id, formId));
    }

    @Select("""
            SELECT r.id,r.form_id,r.name,r.status
            FROM registrations r JOIN forms f ON f.id=r.form_id
            WHERE r.id=#{id} AND f.activity_id=#{activityId}
            """)
    Map<String, Object> findOwnerRegistrationRow(@Param("id") long id, @Param("activityId") String activityId);

    default Optional<Map<String, Object>> findOwnerRegistration(long id, String activityId) {
        return Optional.ofNullable(findOwnerRegistrationRow(id, activityId));
    }

    @Select("""
            SELECT *
            FROM forms
            WHERE activity_id=#{activityId}
            ORDER BY created_at LIMIT 1 FOR UPDATE
            """)
    Map<String, Object> lockActivityFormRow(@Param("activityId") String activityId);

    default Optional<Map<String, Object>> lockActivityForm(String activityId) {
        return Optional.ofNullable(lockActivityFormRow(activityId));
    }

    @Update("""
            UPDATE forms
            SET capacity=#{capacity},registration_deadline=#{deadline},registration_status=#{status},version=version+1
            WHERE id=#{id}
            """)
    void updateSettings(@Param("capacity") Object capacity, @Param("deadline") String deadline, @Param("status") String status, @Param("id") Object id);

    @Select("""
            SELECT f.*,a.title AS activity_title,a.status AS activity_status,a.plan_json,
                   (SELECT count(*) FROM registrations r
                    WHERE r.form_id=f.id AND r.status='active') AS registration_count
            FROM forms f JOIN activities a ON a.id=f.activity_id
            WHERE f.id=#{id}
            """)
    Map<String, Object> findPublicFormRow(@Param("id") String id);

    default Optional<Map<String, Object>> findPublicForm(String id) {
        return Optional.ofNullable(findPublicFormRow(id));
    }

    @Select("""
            SELECT user_id
            FROM activities
            WHERE id=#{activityId}
            """)
    Map<String, Object> findActivityOwnerRow(@Param("activityId") String activityId);

    default Optional<Map<String, Object>> findActivityOwner(String activityId) {
        return Optional.ofNullable(findActivityOwnerRow(activityId));
    }

    @Select("""
            SELECT f.*,a.title AS activity_title,a.status AS activity_status,a.plan_json
            FROM forms f JOIN activities a ON a.id=f.activity_id
            WHERE f.activity_id=#{activityId}
            ORDER BY f.created_at LIMIT 1
            """)
    Map<String, Object> findActivityFormRow(@Param("activityId") String activityId);

    default Optional<Map<String, Object>> findActivityForm(String activityId) {
        return Optional.ofNullable(findActivityFormRow(activityId));
    }

    @Select("""
            SELECT id,name,contact,extra_json,created_at,status,cancelled_at
            FROM registrations
            WHERE form_id=#{formId}
            ORDER BY id
            """)
    List<Map<String, Object>> listRegistrations(@Param("formId") Object formId);
}
