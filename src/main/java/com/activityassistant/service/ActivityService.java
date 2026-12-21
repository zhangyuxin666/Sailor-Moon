/**
 * 【项目源码注解】
 *
 * 代码层：业务服务层
 * 主要职责：实现权限、业务规则、事务和跨模块流程编排。
 * 本文件重点：ActivityService
 * 阅读提示：从 public 方法开始，再追踪 mapper 和外部服务。
 */

package com.activityassistant.service;

import com.activityassistant.entity.Activity;
import com.activityassistant.service.orchestration.ActivityOrchestrator;
import com.activityassistant.service.orchestration.ExecutionJournal;
import com.activityassistant.persistence.ReplicaReads;
import com.activityassistant.mapper.ActivityMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import com.activityassistant.support.Times;
import com.activityassistant.support.PublicErrors;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class ActivityService {
    private final ReplicaReads replicaReads;
    private final ActivityMapper activities;
    private final BackgroundJobService jobs;
    private final AgentRunService agentRuns;
    private final ClassroomService classroom;
    private final ObjectMapper mapper;
    private final ActivityOrchestrator orchestrator;
    private final ExecutionJournal journal;
    private final RunLifecycleService lifecycle;
    private final RegistrationService registrations;
    private final TaskManagementService taskManagement;
    private final ActivityGate gate;
    private final AuditService audit;
    private SearchDualWriter searchDualWriter;

    public ActivityService(ReplicaReads replicaReads, ActivityMapper activities, BackgroundJobService jobs, AgentRunService agentRuns, ClassroomService classroom,
                           ObjectMapper mapper, ActivityOrchestrator orchestrator, ExecutionJournal journal,
                           RunLifecycleService lifecycle, RegistrationService registrations, TaskManagementService taskManagement, ActivityGate gate, AuditService audit) {
        this.audit = audit;
        this.replicaReads = replicaReads;
        this.activities = activities;
        this.jobs = jobs;
        this.agentRuns = agentRuns;
        this.classroom = classroom;
        this.mapper = mapper;
        this.orchestrator = orchestrator;
        this.journal = journal;
        this.lifecycle = lifecycle;
        this.registrations = registrations;
        this.taskManagement = taskManagement;
        this.gate = gate;
    }

    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void searchDualWriter(SearchDualWriter service) {
        searchDualWriter = service;
    }

    @Transactional
    public Map<String, Object> create(AccountPrincipal account, String text, boolean notifyClass, String classId) {
        if (!account.isManager()) throw ApiException.forbidden("只有管理者可以发起活动");
        if (classId == null || classId.isBlank()) throw ApiException.badRequest("请选择活动所属班级");
        classroom.requireClassManager(classId, account);
        return queue(account, text, notifyClass, classId, null);
    }

    public Map<String, Object> run(String runId, String username) {
        Map<String, Object> run = jobs.get(runId);
        if (run == null) throw ApiException.notFound("执行记录不存在: " + runId);
        if (!"activity".equals(run.get("kind"))) {
            throw ApiException.forbidden("不能查看不属于当前账号的执行记录");
        }
        requireOwner(String.valueOf(run.get("ref_id")), username);
        return run;
    }

    // 学习点: 这个事务只覆盖入队前的数据库写入，不会把后续 AI、群聊 等后台流程包进来。
    @Transactional
    public Map<String, Object> queue(AccountPrincipal account, String text, boolean notifyClass,
                                     String classId, JsonNode workflow) {
        return queueForOwner(account.username(), account.id(), text, notifyClass, classId, workflow);
    }

    // 活动归属负责人，执行记录保留实际发布者。调用方须已校验班级及发布权限。
    Map<String, Object> queueForOwner(String owner, String actorId, String text, boolean notifyClass,
                                      String classId, JsonNode workflow) {
        String id = Ids.shortId();
        String now = LocalDateTime.now().toString();
        // 学习点: 先把活动写成 queued，用户马上能拿到 ID，而不是等完整流程执行完。
        activities.insertActivity(id, owner, text.substring(0, Math.min(20, text.length())), text, now);
        String organizationId = null;
        // 仅保存活动所属班级与流程选项，投递时重新校验班级权限。
        if (classId != null && !classId.isBlank()) {
            Map<String, Object> classroom = activities.findClass(classId)
                    .orElseThrow(() -> ApiException.notFound("班级不存在"));
            activities.linkClass(id, classId, classroom.get("organization_id"));
            organizationId = String.valueOf(classroom.get("organization_id"));
            var options = workflow != null && workflow.isObject() ? (com.fasterxml.jackson.databind.node.ObjectNode) workflow.deepCopy() : mapper.createObjectNode();
            options.put("publish_message", notifyClass);
            activities.insertWorkflow(id, options.toString());
        }
        // 学习点: 真正交给后台的是 background_jobs 中的任务，不是在这里直接执行活动流程。
        Map<String, Object> job = jobs.enqueue("activity", id);
        // 学习点: run_id 复用 job_id，用同一个编号关联任务执行状态和工作流状态。
        agentRuns.create(String.valueOf(job.get("id")), "activity", id, organizationId, actorId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("activity_id", id); result.put("run_id", job.get("id")); result.put("status", job.get("status"));
        indexAfterCommit(id);
        return result;
    }

    void indexAfterCommit(String id) {
        if (searchDualWriter != null) searchDualWriter.activityAfterCommit(id);
    }

    public List<Map<String, Object>> list(AccountPrincipal account) {
        if (account.isManager()) return replicaReads.readMapper(ActivityMapper.class, activities, reader -> reader.listManaged(account.id(), account.username()));
        return replicaReads.readMapper(ActivityMapper.class, activities, reader -> reader.listAssigned(account.id()));
    }

    public void requireOwner(String activityId, String username) {
        Map<String, Object> row = activities.findOwner(activityId)
                .orElseThrow(() -> ApiException.notFound("活动不存在: " + activityId));
        if (!username.equals(row.get("user_id"))) throw ApiException.forbidden("只能操作自己创建的活动");
    }

    public Map<String, Object> detail(String activityId, String username) {
        requireOwner(activityId, username);
        Activity activity = java.util.Objects.requireNonNull(activities.findActivity(activityId));
        JsonNode plan = null;
        try { if (activity.planJson() != null) plan = mapper.readTree(activity.planJson()); } catch (Exception ignored) {}
        Map<String, Object> result = new LinkedHashMap<>();
        if ("ready".equals(activity.status())) {
            var current = activities.publicStatus(activityId);
            if (current != null) {
                result.put("public_status", current);
                result.put("status_options", activities.statusOptions(activityId));
            }
        }
        result.put("activity", activityDetails(activity)); result.put("plan", plan);
        Map<String, Object> run = agentRuns.byRef("activity", activityId);
        result.put("run_id", run == null ? null : run.get("id"));
        result.put("tasks", taskManagement.tasks(activityId));
        result.put("forms", activities.listForms(activityId));
        result.put("reminders", activities.listReminders(activityId));
        result.put("steps", replicaReads.readMapper(ActivityMapper.class, activities, reader -> reader.listSteps(activityId))
                .stream().map(this::publicStep).toList());
        result.put("class_chat_available", activities.findChannel(activityId).isPresent());
        result.put("deliveries", replicaReads.readMapper(ActivityMapper.class, activities, reader -> reader.listDeliveries(activityId))
                .stream().map(this::publicDelivery).toList());
        return result;
    }

    @Transactional
    public void updatePublicStatus(String id, AccountPrincipal actor, String code, String revision, String version) {
        if (!actor.isManager()) throw ApiException.forbidden("仅管理者可设置活动状态");
        var managed = activities.lockManagedStatus(id,actor.username(),actor.id());
        if (managed == null) throw ApiException.forbidden("只能设置本组织内自己创建的活动");
        if (!"ready".equals(managed.get("status"))) throw ApiException.badRequest("仅已发布的活动可设置公开状态");
        if (!code.isEmpty() && activities.lockOption(id,code,version) == null)
            throw ApiException.badRequest("该状态已变更或不可用，请刷新后重新选择");
        if (activities.setPublicStatus(id,code.isEmpty() ? null : code,revision) != 1)
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT,"活动状态已更新，请刷新后重试");
        audit.write("activity.public_status.update",actor.id(),(String) managed.get("organization_id"),
                "activity",id,Map.of("code",code.isEmpty() ? "ready" : code));
    }

    private Map<String, Object> activityDetails(Activity activity) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("id", activity.id());
        details.put("user_id", activity.userId());
        details.put("title", activity.title());
        details.put("raw_input", activity.rawInput());
        details.put("plan_json", activity.planJson());
        details.put("status", activity.status());
        details.put("status_label", activities.statusLabel(activity.id(), activity.status()));
        details.put("created_at", activity.createdAt());
        details.put("version", activity.version());
        details.put("cancelled_at", activity.cancelledAt());
        details.put("cancel_reason", activity.cancelReason());
        return details;
    }

    public Map<String,Object> registration(String formId,String name,String contact,Map<String,Object> extra,String requestId,String cancellationToken) {
        return registrations.register(formId,name,contact,extra,requestId,cancellationToken);
    }
    public Map<String,Object> publicForm(String formId){return registrations.metadata(formId);}
    public Map<String,Object> formStats(String activityId,String username){return registrations.stats(activityId,username);}

    public Map<String, Object> cancelReminder(String reminderId, String username) {
        Map<String, Object> row = activities.findReminderActivity(reminderId).orElseThrow(() -> ApiException.notFound("提醒不存在: " + reminderId));
        String activityId=String.valueOf(row.get("activity_id"));
        return gate.during(activityId,true,()->{
            requireOwner(activityId,username);
            var reminder=java.util.Objects.requireNonNull(activities.lockReminder(reminderId));
            if("sent".equals(reminder.get("status")))return Map.of("id",reminderId,"status","sent","message","提醒已经发送，不能撤回");
            activities.cancelReminder(reminderId);
            activities.cancelReminderJob(reminderId);
            return Map.of("id",reminderId,"status","cancelled");
        });
    }

    public Map<String,Object> updateTask(String taskId,String status,AccountPrincipal account){return taskManagement.status(taskId,status,account);}

    public String calendar(String activityId, String username) {
        requireOwner(activityId, username);
        Map<String, Object> result = journal.find("cal:" + activityId, "create_calendar_event");
        if (result == null) throw ApiException.notFound("该活动还没有日历事件");
        Activity activity = java.util.Objects.requireNonNull(activities.findActivity(activityId));
        JsonNode plan = parse(activity.planJson());
        return ActivityManagementService.calendarWithUid(activityId, activity.title(), plan.path("event_time").asText(),
                plan.path("description").asText(), activity.version(), "cancelled".equals(activity.status()),
                String.valueOf(result.get("ics")), gate.timezone());
    }

    public Map<String, Object> sendManual(String activityId, AccountPrincipal account, String content, String requestId) {
        if (!account.isManager()) throw ApiException.forbidden("只有管理者可以发送活动通知");
        requireOwner(activityId, account.username());
        String group = activities.findChannelGroup(activityId)
                .map(row -> String.valueOf(row.get("class_id"))).orElseThrow(() -> ApiException.notFound("该活动没有关联班级"));
        return orchestrator.sendGroupMessage(activityId, group, content, "manual", "manual:" + activityId + ":" + requestId);
    }

    public Map<String, Object> saveRunInput(String runId, String username, JsonNode input) {
        // 学习点: 权限检查放在业务门面，具体等待态校验和落库交给 RunLifecycleService。
        requireOwnedRun(runId, username);
        return lifecycle.saveInput(runId, input);
    }

    public Map<String, Object> resumeRun(String runId, String username) {
        // 学习点: 用户只能恢复自己活动对应的运行，不能只凭 runId 越权操作。
        requireOwnedRun(runId, username);
        return lifecycle.resume(runId);
    }

    private Map<String, Object> requireOwnedRun(String runId, String username) {
        Map<String, Object> run = agentRuns.byId(runId);
        if (run == null) throw ApiException.notFound("运行记录不存在: " + runId);
        if (!"activity".equals(run.get("kind"))) throw ApiException.forbidden("不能操作当前类型的运行记录");
        requireOwner(String.valueOf(run.get("ref_id")), username);
        return run;
    }

    private Map<String, Object> publicStep(Map<String, Object> source) {
        Map<String, Object> item = new LinkedHashMap<>(source);
        item.keySet().removeIf(key -> key.endsWith("_json"));
        boolean failed = "failed".equals(item.get("status")) || item.get("error") != null;
        item.put("error", PublicErrors.message(item.get("error")));
        if (failed) item.put("detail", PublicErrors.message(source.get("error") == null
                ? source.get("detail") : source.get("error")));
        return item;
    }

    private Map<String, Object> publicDelivery(Map<String, Object> source) {
        Map<String, Object> item = new LinkedHashMap<>(source);
        item.put("error", PublicErrors.message(source.get("error")));
        return item;
    }

    private JsonNode parse(String value) {
        try { return mapper.readTree(value == null || "null".equals(value) ? "{}" : value); }
        catch (JsonProcessingException exception) { return mapper.createObjectNode(); }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException exception) { throw new IllegalStateException(exception); }
    }
}
