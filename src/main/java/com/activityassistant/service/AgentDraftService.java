// 分析并保存可编辑草案，校验并发布人工确认的执行计划。

package com.activityassistant.service;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.integration.AiClient;
import com.activityassistant.mapper.AgentDraftMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class AgentDraftService {
    private final AgentDraftMapper drafts;
    private final ClassroomService classroom;
    private final ActivityService activities;
    private final AiClient ai;
    private final AuditService audits;
    private final QqService qq;
    private final ObjectMapper mapper;
    private final RunLifecycleService lifecycle;

    public AgentDraftService(AgentDraftMapper drafts, ClassroomService classroom, ActivityService activities, AiClient ai,
                             AuditService audits, QqService qq, ObjectMapper mapper,
                             RunLifecycleService lifecycle) {
        this.drafts = drafts;
        this.classroom = classroom;
        this.activities = activities;
        this.ai = ai;
        this.audits = audits;
        this.qq = qq;
        this.mapper = mapper;
        this.lifecycle = lifecycle;
    }

    @Transactional
    public Map<String, Object> create(AccountPrincipal account, String classId, String rawInput) {
        if (!account.isManager()) throw ApiException.forbidden("只有管理者可以使用发布 Agent");
        Map<String, Object> classInfo = classroom.requireClassManager(classId, account);
        List<Map<String, Object>> members = drafts.listClassMembers(classId);
        String context = "班级：" + classInfo.get("name") + "；成员数：" + members.size() + "；成员：" + json(members);
        String organizationId = String.valueOf(classInfo.get("organization_id"));
        JsonNode analyzed = ai.analyzeWorkRequest(rawInput, context, organizationId);
        ConfirmedPlans.validateDraft(analyzed);
        ObjectNode draft = analyzed.deepCopy();
        JsonNode workflow = draft.path("workflow");
        if ("activity".equals(draft.path("intent_type").asText())
                && (workflow.path("assign_tasks").asBoolean(false)
                    || workflow.path("create_plan").asBoolean(false)
                    || workflow.path("schedule_reminder").asBoolean(false))) {
            // Planning occurs before review; publishing never silently regenerates this snapshot.
            ObjectNode generated = ai.plan(rawInput, members, organizationId).deepCopy();
            if (!workflow.path("assign_tasks").asBoolean(false)) generated.remove("tasks");
            if (!workflow.path("create_plan").asBoolean(false)) generated.remove("materials");
            draft.set("execution_plan", generated);
            if (workflow.path("create_form").asBoolean(false)
                    && (!draft.path("form_fields").isArray() || draft.path("form_fields").isEmpty()))
                draft.set("form_fields", generated.path("form_fields").deepCopy());
        }
        if ("activity".equals(draft.path("intent_type").asText())
                || "survey".equals(draft.path("intent_type").asText())) {
            normalizeActivityDraft(draft);
        }
        return saveDraft(account, classId, organizationId, rawInput, draft);
    }

    @Transactional
    public Map<String, Object> generateActivity(AccountPrincipal account, String classId, String rawInput) {
        return generateActivity(account, classId, rawInput, null);
    }

    @Transactional
    public Map<String, Object> generateActivity(AccountPrincipal account, String classId, String rawInput,
                                                MultipartFile document) {
        String organizationId = activityOrganization(account, classId);
        if (rawInput == null || rawInput.trim().length() < 2) throw ApiException.badRequest("请描述要组织的活动");
        if (rawInput.length() > 4000) throw ApiException.badRequest("活动描述不能超过 4000 字符");
        Map<String, String> reference = document == null ? null : ActivityReference.read(document);
        List<Map<String, Object>> members = drafts.listClassMembers(classId);
        JsonNode plan = reference == null ? ai.plan(rawInput, members, organizationId)
                : ai.plan(rawInput, members, organizationId, reference);
        ObjectNode draft = mapper.createObjectNode()
                .put("intent_type", "activity").put("complexity", "standard")
                .put("title", plan.path("title").asText())
                .put("description", plan.path("description").asText())
                .put("event_time", plan.path("event_time").asText());
        draft.putObject("workflow").put("create_form", true)
                .put("assign_tasks", !plan.path("tasks").isEmpty()).put("publish_message", false);
        draft.set("form_fields", plan.path("form_fields"));
        draft.set("execution_plan", plan);
        normalizeActivityDraft(draft);
        return saveDraft(account, classId, organizationId, rawInput, draft);
    }

    @Transactional
    public Map<String, Object> createManualActivity(AccountPrincipal account, String classId, JsonNode input) {
        String organizationId = activityOrganization(account, classId);
        ConfirmedPlans.validateDraft(input);
        if (!"activity".equals(input.path("intent_type").asText())) throw ApiException.badRequest("请选择活动类型");
        ObjectNode draft = mapper.createObjectNode().put("intent_type", "activity").put("complexity", "simple")
                .put("title", input.path("title").asText()).put("description", input.path("description").asText())
                .put("event_time", input.path("event_time").asText());
        draft.set("workflow", input.path("workflow"));
        draft.set("form_fields", input.path("form_fields"));
        normalizeActivityDraft(draft);
        return saveDraft(account, classId, organizationId, draft.path("title").asText(), draft);
    }

    private String activityOrganization(AccountPrincipal account, String classId) {
        if (!account.isManager()) throw ApiException.forbidden("只有管理者可以新建活动");
        return String.valueOf(classroom.requireClassManager(classId, account).get("organization_id"));
    }

    private void normalizeActivityDraft(ObjectNode draft) {
        ConfirmedPlans.validateDraft(draft);
        draft.set("form_fields", ConfirmedPlans.fields(draft.path("form_fields"), mapper));
        draft.set("execution_plan", ConfirmedPlans.fromDraft(draft, mapper));
    }

    private Map<String, Object> saveDraft(AccountPrincipal account, String classId, String organizationId,
                                          String rawInput, ObjectNode draft) {
        String id = Ids.shortId();
        String now = LocalDateTime.now().toString();
        drafts.insertDraft(id, organizationId, classId, account.id(), rawInput,
                draft.path("intent_type").asText(), draft.path("complexity").asText(), draft.toString(), now, now);
        audits.write("agent.draft_create", account.id(), organizationId, "agent_draft", id,
                Map.of("intent_type", draft.path("intent_type").asText(), "complexity", draft.path("complexity").asText()));
        return get(account, id);
    }

    public Map<String, Object> get(AccountPrincipal account, String id) {
        Map<String, Object> row = drafts.findVisibleDraft(id, account.id())
                .orElseThrow(() -> ApiException.notFound("草案不存在"));
        Map<String, Object> result = new LinkedHashMap<>(row);
        result.put("draft", parse(String.valueOf(result.remove("draft_json"))));
        return result;
    }

    public List<Map<String, Object>> list(AccountPrincipal account) {
        return draftSummaries(drafts.listVisibleDrafts(account.id()));
    }

    public List<Map<String, Object>> listActivityDrafts(AccountPrincipal account) {
        if (!account.isManager()) throw ApiException.forbidden("只有管理者可以查看活动草案");
        return draftSummaries(drafts.listActivityDrafts(account.id()));
    }

    private List<Map<String, Object>> draftSummaries(List<Map<String, Object>> rows) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>(row);
            JsonNode data = parse(String.valueOf(item.remove("draft_json")));
            item.put("title", data.path("title").asText());
            item.put("summary", data.path("summary").asText());
            result.add(item);
        }
        return result;
    }

    @Transactional
    public Map<String, Object> update(AccountPrincipal account, String id, JsonNode draft) {
        drafts.lockDraft(id)
                .orElseThrow(() -> ApiException.notFound("草案不存在"));
        Map<String, Object> current = get(account, id);
        classroom.requireClassManager(String.valueOf(current.get("class_id")), account);
        if (!"draft".equals(current.get("status"))) throw ApiException.badRequest("只有未发布草案可以修改");
        ConfirmedPlans.validateDraft(draft);
        ObjectNode reviewed = draft.deepCopy();
        JsonNode original=(JsonNode)current.get("draft");
        reviewed.remove("generation");if(original.path("generation").isObject())reviewed.set("generation",original.path("generation").deepCopy());
        if(reviewed.path("execution_plan").isObject()) {
            ObjectNode execution=(ObjectNode)reviewed.path("execution_plan");execution.remove(List.of("generation","analysis_generation"));
            for(String key:List.of("generation","analysis_generation"))if(original.path("execution_plan").path(key).isObject())execution.set(key,original.path("execution_plan").path(key).deepCopy());
        }
        if ("activity".equals(reviewed.path("intent_type").asText())
                || "survey".equals(reviewed.path("intent_type").asText())) {
            if (reviewed.path("workflow").path("assign_tasks").asBoolean(false)
                    && !reviewed.path("execution_plan").isObject())
                throw ApiException.badRequest("旧草案缺少已确认的任务方案，请重新生成后确认");
            reviewed.set("form_fields", ConfirmedPlans.fields(reviewed.path("form_fields"), mapper));
            reviewed.set("execution_plan", ConfirmedPlans.fromDraft(reviewed, mapper));
        }
        drafts.updateDraft(reviewed.path("intent_type").asText(), reviewed.path("complexity").asText(), reviewed.toString(), LocalDateTime.now().toString(), id);
        audits.write("agent.draft_update", account.id(), String.valueOf(current.get("organization_id")), "agent_draft", id, null);
        return get(account, id);
    }

    @Transactional
    public Map<String, Object> publish(AccountPrincipal account, String id) {
        // Serialize updates/publication, and publish the reviewed plan in the same transaction as queueing.
        drafts.lockDraft(id)
                .orElseThrow(() -> ApiException.notFound("草案不存在"));
        Map<String, Object> current = get(account, id);
        classroom.requireClassManager(String.valueOf(current.get("class_id")), account);
        if ("published".equals(current.get("status"))) {
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("status", "published");
            response.put("result_type", current.get("result_type"));
            response.put("result_id", current.get("result_id"));
            response.put("idempotent", true);
            addRunState(response, current.get("result_type"), current.get("result_id"));
            return response;
        }
        if (!"draft".equals(current.get("status"))) throw ApiException.badRequest("草案正在发布，请勿重复操作");
        if (drafts.startPublishing(LocalDateTime.now().toString(), id) == 0)
            throw ApiException.badRequest("草案正在发布，请勿重复操作");
        JsonNode draft = (JsonNode) current.get("draft");
        ConfirmedPlans.validateDraft(draft);
        try {
            // 使用加锁后读取的草案校验用户已确认内容，再根据草案意图执行发布。
            PublishOutcome result = execute(account, current, draft);
            drafts.publish(result.type(), result.id(), LocalDateTime.now().toString(), id);
            audits.write("agent.draft_publish", account.id(), String.valueOf(current.get("organization_id")), result.type(), result.id(), Map.of("draft_id", id));
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("status", "published");
            response.put("result_type", result.type());
            response.put("result_id", result.id());
            if (result.runId() != null) response.put("run_id", result.runId());
            if (result.runStatus() != null) response.put("run_status", result.runStatus());
            if (!result.missingInformation().isEmpty()) response.put("missing_information", result.missingInformation());
            return response;
        } catch (RuntimeException exception) {
            drafts.restoreDraft(LocalDateTime.now().toString(), id);
            throw exception;
        }
    }

    private PublishOutcome execute(AccountPrincipal account, Map<String, Object> current, JsonNode draft) {
        String intent = draft.path("intent_type").asText();
        String classId = String.valueOf(current.get("class_id"));
        if ("assignment".equals(intent)) {
            if (draft.path("deadline").asText().isBlank()) throw ApiException.badRequest("发布作业前必须确认截止时间");
            Map<String, Object> todo = classroom.createTodo(account, classId, new ApiModels.TodoCreateRequest(
                    draft.path("title").asText(), draft.path("description").asText(draft.path("summary").asText()),
                    draft.path("deadline").asText(), "homework"), draft.path("workflow").path("publish_message").asBoolean(true));
            return new PublishOutcome("todo", String.valueOf(todo.get("id")), null, "queued", List.of());
        }
        if ("activity".equals(intent) || "survey".equals(intent)) {
            if (draft.path("workflow").path("assign_tasks").asBoolean(false)
                    && !draft.path("execution_plan").isObject())
                throw ApiException.badRequest("旧草案缺少已确认的任务方案，请重新生成后确认");
            ObjectNode confirmed = ConfirmedPlans.fromDraft(draft, mapper);
            if (!draft.path("workflow").path("assign_tasks").asBoolean(false)) confirmed.putArray("tasks");
            validateAssignees(classId, confirmed);
            String text = activityText(draft);
            Map<String, Object> queued = activities.queue(account, text, draft.path("workflow").path("publish_message").asBoolean(true),
                    classId, draft.path("workflow"));
            String activityId = String.valueOf(queued.get("activity_id"));
            String runId = String.valueOf(queued.get("run_id"));
            confirmed.put("draft_id", String.valueOf(current.get("id")));
            drafts.saveActivityPlan(confirmed.path("title").asText(), confirmed.toString(), activityId);
            drafts.saveRunPlan(confirmed.toString(), LocalDateTime.now().toString(), runId);
            List<String> missing = unresolvedMissingInformation(draft, intent);
            String runStatus = "pending";
            // 学习点: 缺信息时活动已经创建，但编排不会开始；等待用户通过 run_id 提交补充信息。
            if (!missing.isEmpty()) {
                lifecycle.pauseForInput(runId, activityId, missing);
                runStatus = "waiting_input";
            }
            return new PublishOutcome("activity", activityId, runId, runStatus, missing);
        }
        if (!draft.path("workflow").path("publish_message").asBoolean(true))
            throw ApiException.badRequest("此通知草案已关闭群消息。仅站内发布请使用作业与待办或活动草案。");
        Map<String, Object> classInfo = classroom.requireClassManager(classId, account);
        if (classInfo.get("qq_group_openid") == null) throw ApiException.badRequest("班级尚未绑定 QQ 群，无法发布通知");
        String group = String.valueOf(classInfo.get("qq_group_openid"));
        if (!qq.isGroupAuthorized(String.valueOf(classInfo.get("organization_id")), group))
            throw ApiException.forbidden("班级 QQ 群绑定已失效，请重新选择授权群");
        Map<String, Object> sent = qq.sendGroup(group,
                "【班级通知】" + draft.path("title").asText() + "\n" + draft.path("description").asText(draft.path("summary").asText()),
                "agent-notice:" + current.get("id"));
        return new PublishOutcome("notice", sent.get("id") == null ? Ids.shortId() : String.valueOf(sent.get("id")),
                null, "queued", List.of());
    }

    private String activityText(JsonNode draft) {
        String text = draft.path("title").asText() + "。" + draft.path("description").asText(draft.path("summary").asText());
        String eventTime = draft.path("event_time").asText();
        return eventTime.isBlank() ? text : text + "。活动时间：" + eventTime;
    }

    private List<String> unresolvedMissingInformation(JsonNode draft, String intent) {
        // 学习点: 以当前草案字段重新判断缺口，避免用户手工填了时间后仍保留 AI 之前的旧提示。
        List<String> missing = new ArrayList<>();
        draft.path("missing_information").forEach(item -> {
            String question = item.asText();
            if (!question.isBlank() && (isTimeQuestion(question)
                    || draft.path("input").path("answers").path(question).asText().isBlank()))
                missing.add(question);
        });
        String eventTime = draft.path("event_time").asText();
        if (!eventTime.isBlank()) {
            missing.removeIf(this::isTimeQuestion);
        } else if ("activity".equals(intent)
                || draft.path("workflow").path("create_calendar").asBoolean(false)
                || draft.path("workflow").path("schedule_reminder").asBoolean(false)) {
            if (missing.stream().noneMatch(this::isTimeQuestion)) missing.add("请确认活动时间");
        }
        return missing;
    }

    private void addRunState(Map<String, Object> response, Object resultType, Object resultId) {
        if (!"activity".equals(resultType) || resultId == null) return;
        drafts.findResultRun(String.valueOf(resultId))
                .ifPresent(run -> {
                    response.put("run_id", run.get("id"));
                    response.put("run_status", run.get("status"));
                });
    }

    private boolean isTimeQuestion(String text) {
        return text.contains("活动时间") || text.contains("活动日期") || text.contains("开始时间") || text.contains("event_time");
    }

    private void validateAssignees(String classId, JsonNode plan) {
        if (plan.path("tasks").isEmpty()) return;
        List<String> members = drafts.listActiveMembers(classId)
                .stream().map(row -> String.valueOf(row.get("account_id"))).toList();
        for (JsonNode task : plan.path("tasks")) {
            if (!members.contains(task.path("account_id").asText()))
                ((ObjectNode)task).put("account_id", "").put("assignee", "待分配").put("unassigned_reason", "负责人未指定、已失效或不属于当前班级");
        }
    }

    private String json(Object value) {
        try { return mapper.writeValueAsString(value); }
        catch (JsonProcessingException exception) { throw new IllegalStateException(exception); }
    }

    private JsonNode parse(String value) {
        try { return mapper.readTree(value); }
        catch (JsonProcessingException exception) { throw new IllegalStateException(exception); }
    }

    private record PublishOutcome(String type, String id, String runId, String runStatus,
                                  List<String> missingInformation) {
    }
}
