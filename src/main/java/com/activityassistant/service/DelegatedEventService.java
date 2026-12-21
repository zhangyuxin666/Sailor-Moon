package com.activityassistant.service;

import com.activityassistant.mapper.AgentDraftMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.WorkspaceAccess;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

/** 工作台的授权只覆盖具体操作和班级，不授予活动负责人身份。 */
@Service
public class DelegatedEventService {
    private static final String PUBLISH = "school:activity:publish";
    private static final String EDIT = "school:activity:edit";
    private static final String ATTENDANCE = "school:attendance:manage";
    private static final String FEEDBACK = "school:feedback:view";
    private final WorkspaceAccess access;
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final ActivityService activities;
    private final ActivityManagementService management;
    private final AgentDraftMapper drafts;
    private final ActivityGate gate;
    private final ParticipationService participation;

    public DelegatedEventService(WorkspaceAccess access, JdbcTemplate db, ObjectMapper mapper,
                                 ActivityService activities, ActivityManagementService management,
                                 AgentDraftMapper drafts, ActivityGate gate, ParticipationService participation) {
        this.access = access;
        this.db = db;
        this.mapper = mapper;
        this.activities = activities;
        this.management = management;
        this.drafts = drafts;
        this.gate = gate;
        this.participation = participation;
    }

    // 只返回完成本次操作需要的活动信息，不返回任务、报名资料或其他活动管理信息。
    public Map<String, ?> choices(AccountPrincipal actor, String org, String classId, String permission) {
        if (!Set.of(EDIT, ATTENDANCE, FEEDBACK).contains(permission)) throw ApiException.forbidden("请选择可用的操作");
        access.requireClass(actor, org, classId, permission);
        return Map.of("items", db.queryForList("""
                select a.id, a.title, a.status, a.version, a.plan_json::jsonb->>'event_time' event_time,
                       case when ? then a.plan_json::jsonb->>'description' end description,
                       (? and coalesce(s.attendance_open,false) and a.status='ready') attendance_open
                from activities a join activity_classes ac on ac.activity_id=a.id
                join class_organizations co on co.class_id=ac.class_id and co.organization_id=ac.organization_id
                left join participation_settings s on s.activity_id=a.id
                where ac.organization_id=? and ac.class_id=?
                  and (a.status='ready' or (? and a.status='finished'))
                order by a.created_at desc, a.id
                """, EDIT.equals(permission), ATTENDANCE.equals(permission), org, classId, FEEDBACK.equals(permission)));
    }

    @Transactional
    public Map<String, ?> publish(AccountPrincipal actor, String org, String classId, JsonNode input) {
        access.requireClass(actor, org, classId, PUBLISH);
        fields(input, Set.of("title", "description", "event_time"));
        String title = text(input, "title", "活动名称", 200, true);
        String description = text(input, "description", "活动说明", 2000, false);
        String time = future(input.path("event_time").asText(""));
        String owner = db.queryForList("""
                select a.username from organizations o join accounts a on a.id=o.owner_account_id
                join organization_members m on m.organization_id=o.id and m.account_id=a.id
                join class_organizations co on co.organization_id=o.id
                where o.id=? and co.class_id=? and a.status='active' and a.role='manager'
                  and m.role in ('owner','manager') for share of co, o, a, m
                """, String.class, org, classId).stream().findFirst()
                .orElseThrow(() -> ApiException.forbidden("请联系组织负责人确认班级归属和账号状态"));

        ObjectNode draft = mapper.createObjectNode().put("intent_type", "activity").put("title", title)
                .put("description", description).put("event_time", time);
        // 固定工作流，只开放报名和日历，不可借发布活动向群聊发消息或给其他成员派任务。
        ObjectNode workflow = draft.putObject("workflow").put("create_form", true).put("create_calendar", true)
                .put("publish_message", false).put("assign_tasks", false).put("schedule_reminder", false);
        ObjectNode plan = ConfirmedPlans.fromDraft(draft, mapper);
        var queued = activities.queueForOwner(owner, actor.id(), title + "\n" + description, false, classId, workflow);
        String id = queued.get("activity_id").toString();
        drafts.saveActivityPlan(title, plan.toString(), id);
        drafts.saveRunPlan(plan.toString(), LocalDateTime.now().toString(), queued.get("run_id").toString());
        gate.audit(id, actor.id(), "activity.delegated_publish", "activity", id, Map.of("class_id", classId));
        return Map.of("activity_id", id, "status", "queued");
    }

    @Transactional
    public Map<String, ?> edit(AccountPrincipal actor, String org, String classId, String id, JsonNode input) {
        var activity = lock(actor, org, classId, id, EDIT);
        fields(input, Set.of("title", "description", "event_time", "expected_version"));
        if (!"ready".equals(activity.get("status"))) throw ApiException.badRequest("仅已发布且未结束的活动可以修改");
        gate.version(activity, input.path("expected_version"));
        ObjectNode plan = (ObjectNode) gate.parse(activity.get("plan_json"));
        String oldTitle = activity.get("title").toString();
        String title = input.has("title") ? text(input, "title", "活动名称", 200, true) : oldTitle;
        String description = input.has("description") ? text(input, "description", "活动说明", 2000, false)
                : plan.path("description").asText("");
        String previous = plan.path("event_time").asText("");
        boolean rescheduled = input.has("event_time") && (previous.isBlank()
                || !gate.time(previous).equals(gate.time(input.path("event_time").asText(""))));
        if (!rescheduled && oldTitle.equals(title) && plan.path("description").asText("").equals(description))
            return Map.of("activity_id", id, "version", input.path("expected_version").asInt(), "title", title, "event_time", previous);
        if (rescheduled) {
            String time = future(input.path("event_time").asText(""));
            management.checkDeadlines(id, time);
            plan.put("event_time", time);
        }
        if (!oldTitle.equals(title)) {
            db.update("update activities set title=? where id=?", title, id);
            db.update("update forms set title=? where activity_id=? and title=?", title + "报名表", id, oldTitle + "报名表");
            if (!rescheduled) db.update("""
                    update reminders set message=replace(message, ?, ?)
                    where activity_id=? and status='scheduled'
                    """, "活动「" + oldTitle + "」", "活动「" + title + "」", id);
        }
        plan.put("title", title).put("description", description);
        int version = input.path("expected_version").asInt() + 1;
        management.saveEditedPlan(id, version, plan, title, rescheduled);
        activities.indexAfterCommit(id);
        gate.audit(id, actor.id(), "activity.delegated_edit", "activity", id,
                Map.of("class_id", classId, "version", version, "rescheduled", rescheduled));
        return Map.of("activity_id", id, "version", version, "title", title, "event_time", plan.path("event_time").asText());
    }

    @Transactional
    public Map<String, ?> roster(AccountPrincipal actor, String org, String classId, String id) {
        lockOpenAttendance(actor, org, classId, id);
        return Map.of("items", db.queryForList("""
                select a.id account_id, a.display_name, a.username, (ci.account_id is not null) checked_in
                from activity_participants p join accounts a on a.id=p.account_id and a.status='active'
                join class_members cm on cm.account_id=a.id and cm.class_id=?
                join organization_members om on om.account_id=a.id and om.organization_id=?
                left join activity_check_ins ci on ci.activity_id=p.activity_id and ci.account_id=a.id
                where p.activity_id=? order by a.display_name,a.username
                """, classId, org, id));
    }

    @Transactional
    public Map<String, ?> checkIn(AccountPrincipal actor, String org, String classId, String id, JsonNode input) {
        var activity = lockOpenAttendance(actor, org, classId, id);
        fields(input, Set.of("request_id", "account_id"));
        String account = text(input, "account_id", "签到成员", 32, true);
        return participation.recordCheckIn(id, actor, activity, account, input.path("request_id").asText());
    }

    private Map<String,Object> lockOpenAttendance(AccountPrincipal actor, String org, String classId, String id) {
        var activity = lock(actor, org, classId, id, ATTENDANCE);
        if (!"ready".equals(activity.get("status")) || !Boolean.TRUE.equals(activity.get("attendance_open")))
            throw ApiException.badRequest("负责人尚未开放签到，或签到已结束");
        return activity;
    }

    @Transactional
    public Map<String, ?> feedback(AccountPrincipal actor, String org, String classId, String id) {
        var activity = lock(actor, org, classId, id, FEEDBACK);
        if (!Set.of("ready", "finished").contains(activity.get("status")))
            throw ApiException.notFound("本班没有可查看反馈的这项活动");
        // 同时校验当前班级和组织关系。只读取本人同意分享的文字，不返回身份或个人评分。
        var rows = db.queryForList("""
                select f.rating, case when f.share_with_delegates then f.comment end as shared_comment
                from activity_feedback f join accounts a on a.id=f.account_id and a.status='active'
                join class_members cm on cm.account_id=a.id and cm.class_id=?
                join organization_members om on om.account_id=a.id and om.organization_id=?
                where f.activity_id=? order by shared_comment
                """, classId, org, id);
        Map<Integer,Integer> ratings = new TreeMap<>();
        for (int score=1; score<=5; score++) ratings.put(score, 0);
        int sum = 0;
        List<String> comments = new ArrayList<>();
        for (var row : rows) {
            int rating = ((Number) row.get("rating")).intValue();
            ratings.merge(rating, 1, Integer::sum);
            sum += rating;
            if (row.get("shared_comment") instanceof String comment && !comment.isBlank()) comments.add(comment);
        }
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("count", rows.size());
        result.put("average_rating", rows.isEmpty() ? null :
                BigDecimal.valueOf(sum).divide(BigDecimal.valueOf(rows.size()), 2, RoundingMode.HALF_UP));
        result.put("ratings", ratings);
        result.put("comments", comments);
        return result;
    }

    // 授权班级、活动所属班级与班级当前组织须同时匹配，避免用甲班的授权操作乙班的活动。
    private Map<String,Object> lock(AccountPrincipal actor, String org, String classId, String id, String permission) {
        access.requireClass(actor, org, classId, permission);
        return db.queryForList("""
                select a.id, a.title, a.status, a.version, a.plan_json, s.attendance_open
                from activities a join activity_classes ac on ac.activity_id=a.id
                join class_organizations co on co.class_id=ac.class_id and co.organization_id=ac.organization_id
                left join participation_settings s on s.activity_id=a.id
                where ac.organization_id=? and ac.class_id=? and a.id=?
                for update of a for share of ac, co
                """, org, classId, id).stream().findFirst().orElseThrow(() -> ApiException.notFound("本班没有此活动"));
    }

    private String future(String raw) {
        Instant time = gate.time(raw);
        if (!time.isAfter(Instant.now())) throw ApiException.badRequest("请选择未来的活动时间");
        return time.toString();
    }

    private static void fields(JsonNode input, Set<String> allowed) {
        if (!input.isObject()) throw ApiException.badRequest("请求格式无效");
        input.fieldNames().forEachRemaining(key -> {
            if (!allowed.contains(key)) throw ApiException.badRequest("请求含不支持的字段：" + key);
        });
    }

    private static String text(JsonNode input, String field, String label, int max, boolean required) {
        if (input.has(field) && !input.get(field).isTextual()) throw ApiException.badRequest(label + "须为文字");
        String value = input.path(field).asText("").strip();
        if (required && value.isEmpty()) throw ApiException.badRequest("请填写" + label);
        if (value.length() > max) throw ApiException.badRequest(label + "最多" + max + "字");
        return value;
    }
}
