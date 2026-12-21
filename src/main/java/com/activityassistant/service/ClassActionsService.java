package com.activityassistant.service;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.mapper.ClassroomMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.WorkspaceAccess;
import com.activityassistant.support.ApiException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Map;

/** 班级内的委托操作，各自按操作权限和班级范围校验。 */
@Service
@Transactional
public class ClassActionsService {
    private static final String MEMBERS = "school:member:manage";
    private static final String PUBLISH = "school:assignment:publish";
    private static final String REVIEW = "school:assignment:review";
    private static final String NOTICE = "school:notice:publish";

    private final WorkspaceAccess access;
    private final ClassroomService classroom;
    private final ClassroomMapper classroomData;
    private final ClassNotificationService notifications;
    private final AuditService audits;
    private final JdbcTemplate db;

    public ClassActionsService(WorkspaceAccess access, ClassroomService classroom, ClassroomMapper classroomData,
                               ClassNotificationService notifications, AuditService audits, JdbcTemplate db) {
        this.access = access;
        this.classroom = classroom;
        this.classroomData = classroomData;
        this.notifications = notifications;
        this.audits = audits;
        this.db = db;
    }

    public Map<String,Object> members(AccountPrincipal actor, String org, String classId) {
        access.requireClass(actor, org, classId, MEMBERS);
        String name = classroomData.findClass(classId).map(row -> row.get("name").toString())
                .orElseThrow(() -> ApiException.notFound("班级不存在"));
        return Map.of("name", name, "members", classroomData.listClassMembers(classId));
    }

    public Map<String,Object> invitation(AccountPrincipal actor, String org, String classId) {
        access.requireClass(actor, org, classId, MEMBERS);
        var invite = classroomData.invite(classId, org);
        return invite == null ? Map.of() : invite;
    }

    public Map<String,Object> changeInvitation(AccountPrincipal actor, String org, String classId, boolean enabled) {
        access.requireClass(actor, org, classId, MEMBERS);
        return classroom.changeClassInvitation(actor, org, classId, enabled);
    }

    public Map<String,Object> addStudent(AccountPrincipal actor, String org, String classId, ApiModels.RosterMember body) {
        access.requireClass(actor, org, classId, MEMBERS);
        return classroom.addNewStudent(actor, org, classId, body);
    }

    public Map<String,Object> publishOptions(AccountPrincipal actor, String org, String classId) {
        access.requireClass(actor, org, classId, PUBLISH);
        Long count = db.queryForObject("select count(*) from class_members where class_id=?", Long.class, classId);
        return Map.of("member_count", count, "can_notify", access.hasClass(actor, org, classId, NOTICE));
    }

    public Map<String,Object> publishAssignment(AccountPrincipal actor, String org, String classId,
                                                ApiModels.TodoCreateRequest body) {
        access.requireClass(actor, org, classId, PUBLISH);
        boolean notify = Boolean.TRUE.equals(body.notifyClass());
        if (notify) access.requireClass(actor, org, classId, NOTICE);
        if (!"homework".equals(body.kind())) throw ApiException.badRequest("这里只能布置作业");
        try {
            var deadline = java.time.format.DateTimeFormatter.ISO_DATE_TIME
                    .parseBest(body.deadline(), OffsetDateTime::from, LocalDateTime::from);
            boolean future = deadline instanceof OffsetDateTime dt ? dt.isAfter(OffsetDateTime.now())
                    : ((LocalDateTime) deadline).isAfter(LocalDateTime.now());
            if (!future) throw ApiException.badRequest("请选择未来的截止时间");
        } catch (DateTimeParseException e) {
            throw ApiException.badRequest("截止时间格式无效");
        }
        return classroom.createClassTodo(actor, org, classId, body, notify);
    }

    public Map<String,Object> assignments(AccountPrincipal actor, String org, String classId) {
        access.requireClass(actor, org, classId, REVIEW);
        return Map.of("todos", db.queryForList("""
                SELECT t.id, t.title, t.deadline, count(ta.account_id) AS total_count,
                       count(ta.account_id) FILTER (WHERE ta.status='done') AS done_count
                FROM todos t LEFT JOIN todo_assignees ta ON ta.todo_id=t.id
                WHERE t.class_id=? AND t.kind='homework'
                GROUP BY t.id ORDER BY t.created_at DESC, t.id
                """, classId));
    }

    private Map<String,Object> requireAssignment(AccountPrincipal actor, String org, String classId, String todoId) {
        access.requireClass(actor, org, classId, REVIEW);
        return classroomData.findTodo(todoId)
                .filter(row -> classId.equals(row.get("class_id")) && "homework".equals(row.get("kind")))
                .orElseThrow(() -> ApiException.notFound("本班没有这项作业"));
    }

    public Map<String,Object> assignment(AccountPrincipal actor, String org, String classId, String todoId) {
        var todo = requireAssignment(actor, org, classId, todoId);
        // 检查作业只显示核对提交所需的信息，不包含成员登录名和账号状态。
        var submissions = db.queryForList("""
                SELECT a.id AS account_id, a.display_name, a.student_no, ta.status, ta.note,
                       ta.original_filename, ta.submitted_at
                FROM todo_assignees ta JOIN accounts a ON a.id=ta.account_id
                WHERE ta.todo_id=? ORDER BY a.student_no, a.display_name, a.id
                """, todoId);
        return Map.of("todo", todo, "participants", submissions);
    }

    public ClassroomService.SubmissionDownload submission(AccountPrincipal actor, String org, String classId,
                                                          String todoId, String accountId) {
        requireAssignment(actor, org, classId, todoId);
        return classroom.readSubmission(todoId, accountId);
    }

    public Map<String,Object> publishNotice(AccountPrincipal actor, String org, String classId,
                                           String title, String content) {
        var sent = notifications.publishNotice(actor, org, classId, "【班级通知】" + title.strip() + "\n" + content.strip());
        audits.write("class.notice.publish", actor.id(), org, "class", classId, Map.of("message_id", sent.get("id")));
        return sent;
    }
}
