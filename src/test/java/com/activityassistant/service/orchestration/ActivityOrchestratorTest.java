// 验证按顺序执行工作流、复用完成步骤和避免重复副作用。

package com.activityassistant.service.orchestration;

import com.activityassistant.config.AppProperties;
import com.activityassistant.integration.AiClient;
import com.activityassistant.mapper.ActivityWorkflowMapper;
import com.activityassistant.service.AgentRunService;
import com.activityassistant.service.ClassNotificationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityOrchestratorTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void runsBusinessStepsInTheSpecifiedOrderAndRecordsIdempotencyKeys() throws Exception {
        // 学习点: Arrange：用固定活动和 Fake 依赖准备一个可重复的测试场景。
        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("id", "a1");
        activity.put("raw_input", "plan a welcome event");
        activity.put("title", "Welcome event");
        activity.put("plan_json", null);
        JsonNode plan = samplePlan();
        FakeDb db = new FakeDb(activity);
        FakeAgentRuns agentRuns = new FakeAgentRuns();
        FakeAiClient ai = new FakeAiClient(properties(), plan);
        FakeClassNotificationService chat = new FakeClassNotificationService();
        FakeJournal journal = new FakeJournal();
        ActivityOrchestrator orchestrator = new ActivityOrchestrator(
                db, agentRuns, ai, chat, mapper, properties(), journal, null);

        // 学习点: Act：只执行一次完整的活动编排。
        Map<String, Object> result = orchestrator.run("a1");

        // 学习点: Assert：分别验证返回值、状态顺序、步骤顺序、幂等键和外部副作用次数。
        assertThat(result).containsEntry("activity_id", "a1");
        assertThat(result.get("form_id")).isNotNull();
        assertThat(result.get("reminder_id")).isNotNull();
        assertThat(result.get("plan")).isEqualTo(plan);
        assertThat(agentRuns.events).containsExactly(
                "start", "phase:planning", "planned", "phase:execution", "phase:delivery", "complete");
        assertThat(journal.steps()).containsSubsequence(
                "generate_plan", "create_form", "assign_tasks", "create_calendar_event",
                "schedule_reminder", "publish_chat", "complete_delivery");
        assertThat(journal.keys()).containsSubsequence(
                "plan:a1", "form:a1", "tasks:a1", "cal:a1", "reminder:a1",
                "chat:announcement:a1", "delivery:a1");
        assertThat(db.updates).contains("running:a1");
        assertThat(db.updates).contains("ready:a1");
        assertThat(chat.sentContents).hasSize(1);
    }

    @Test
    void rerunReusesCompletedStepsAndDoesNotDuplicateSideEffects() throws Exception {
        // 学习点: 这个测试故意对同一个活动连续执行两次，检查第二次是否复用第一次的结果。
        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("id", "a1");
        activity.put("raw_input", "plan a welcome event");
        activity.put("title", "Welcome event");
        activity.put("plan_json", null);
        FakeDb db = new FakeDb(activity);
        FakeAgentRuns agentRuns = new FakeAgentRuns();
        FakeAiClient ai = new FakeAiClient(properties(), samplePlan());
        FakeClassNotificationService chat = new FakeClassNotificationService();
        FakeJournal journal = new FakeJournal();
        ActivityOrchestrator orchestrator = new ActivityOrchestrator(
                db, agentRuns, ai, chat, mapper, properties(), journal, null);

        Map<String, Object> first = orchestrator.run("a1");
        Map<String, Object> second = orchestrator.run("a1");

        // 学习点: 返回结果应相同，所有关键副作用计数都应保持为 1。
        assertThat(second.get("form_id")).isEqualTo(first.get("form_id"));
        assertThat(second.get("reminder_id")).isEqualTo(first.get("reminder_id"));
        assertThat(ai.planCalls).isEqualTo(1);
        assertThat(db.formInserts).isEqualTo(1);
        assertThat(db.taskInserts).isEqualTo(1);
        assertThat(db.reminderInserts).isEqualTo(1);
        assertThat(chat.sentContents).hasSize(1);
    }

    @Test
    void resumedRunPassesSupplementalInputToPlanner() throws Exception {
        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("id", "a1");
        activity.put("raw_input", "plan a welcome event");
        activity.put("title", "Welcome event");
        activity.put("plan_json", null);
        FakeDb db = new FakeDb(activity);
        FakeAgentRuns agentRuns = new FakeAgentRuns();
        agentRuns.run = Map.of("input_json", "{\"event_time\":\"2026-10-20T19:00:00\"}");
        FakeAiClient ai = new FakeAiClient(properties(), samplePlan());
        FakeClassNotificationService chat = new FakeClassNotificationService();
        FakeJournal journal = new FakeJournal();
        ActivityOrchestrator orchestrator = new ActivityOrchestrator(
                db, agentRuns, ai, chat, mapper, properties(), journal, null);

        orchestrator.run("a1");

        assertThat(ai.inputs).hasSize(1);
        assertThat(ai.inputs.get(0))
                .contains("plan a welcome event")
                .contains("用户补充信息")
                .contains("2026-10-20T19:00:00");
    }


    @Test
    void confirmedSnapshotExecutesReviewedQuestionsWithoutCallingAi() throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode plan = (com.fasterxml.jackson.databind.node.ObjectNode) samplePlan();
        plan.put("plan_source", "confirmed_draft").put("title", "Reviewed survey");
        plan.set("form_fields", mapper.readTree("""
                [{"name":"destination","label":"Destination","type":"select","options":["Park","Museum"],"required":true},
                 {"name":"contact","label":"School email","type":"text","required":true},
                 {"name":"name","label":"Your name","type":"text","required":true}]
                """));
        Map<String, Object> activity = activityWithPlan(plan);
        FakeDb db = new FakeDb(activity);
        FakeAiClient ai = new FakeAiClient(properties(), samplePlan());
        ActivityOrchestrator orchestrator = new ActivityOrchestrator(
                db, new FakeAgentRuns(), ai, new FakeClassNotificationService(), mapper, properties(), new FakeJournal(), null);

        Map<String, Object> result = orchestrator.run("a1");

        assertThat(ai.planCalls).isZero();
        assertThat(mapper.readTree(db.formFieldsJson)).isEqualTo(plan.path("form_fields"));
        assertThat(((JsonNode) result.get("plan")).path("title").asText()).isEqualTo("Reviewed survey");
    }

    @Test
    void confirmedEmptyWorkflowDoesNotFallBackToExecutingAllTools() throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode plan = (com.fasterxml.jackson.databind.node.ObjectNode) samplePlan();
        plan.put("plan_source", "confirmed_draft");
        plan.set("tool_intents", mapper.createArrayNode());
        FakeDb db = new FakeDb(activityWithPlan(plan));
        FakeAiClient ai = new FakeAiClient(properties(), samplePlan());
        FakeClassNotificationService chat = new FakeClassNotificationService();
        FakeJournal journal = new FakeJournal();
        ActivityOrchestrator orchestrator = new ActivityOrchestrator(
                db, new FakeAgentRuns(), ai, chat, mapper, properties(), journal, null);

        orchestrator.run("a1");

        assertThat(ai.planCalls).isZero();
        assertThat(db.formInserts).isZero();
        assertThat(db.taskInserts).isZero();
        assertThat(db.reminderInserts).isZero();
        assertThat(chat.sentContents).isEmpty();
        assertThat(journal.steps()).doesNotContain("create_form", "assign_tasks", "create_calendar_event", "schedule_reminder", "publish_chat");
    }

    @Test
    void failedStepIsRecordedAndRecoveryReusesTheSuccessfulPlan() throws Exception {
        FakeDb db = new FakeDb(activityWithPlan(samplePlan()));
        db.failForm = true;
        FakeAiClient ai = new FakeAiClient(properties(), samplePlan());
        FakeAgentRuns runs = new FakeAgentRuns();
        FakeJournal journal = new FakeJournal();
        ActivityOrchestrator orchestrator = new ActivityOrchestrator(
                db, runs, ai, new FakeClassNotificationService(), mapper, properties(), journal, null);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> orchestrator.run("a1"))
                .isInstanceOf(com.activityassistant.support.ApiException.class);
        assertThat(journal.statuses).contains("create_form:failed");
        assertThat(journal.statuses).doesNotContain("create_form:done");
        assertThat(runs.events).contains("fail");

        db.failForm = false;
        orchestrator.run("a1");

        assertThat(ai.planCalls).isZero();
        assertThat(db.formInserts).isEqualTo(1);
        assertThat(journal.statuses).contains("create_form:done");
    }

    private Map<String, Object> activityWithPlan(JsonNode plan) {
        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("id", "a1");
        activity.put("raw_input", "plan a welcome event");
        activity.put("title", "Welcome event");
        activity.put("plan_json", plan.toString());
        return activity;
    }

    private JsonNode samplePlan() throws Exception {
        return mapper.readTree("""
                {
                  "title": "Welcome event",
                  "event_time": "2026-10-20T19:00:00",
                  "description": "Meet new classmates",
                  "remind_minutes_before": 60,
                  "materials": ["water"],
                  "tool_intents": [
                    {"tool": "create_form"},
                    {"tool": "assign_tasks"},
                    {"tool": "create_calendar"},
                    {"tool": "schedule_reminder"},
                    {"tool": "publish_message"}
                  ],
                  "form_fields": [],
                  "tasks": [{"title": "Buy water", "account_id": "acct-1", "assignee": "Alice"}]
                }
                """);
    }

    private AppProperties properties() {
        return new AppProperties("http://localhost", false, 1, 1, 1, "/tmp",
                "Asia/Shanghai", "http://ai.local", "token", Duration.ofSeconds(1));
    }

    private static final class FakeDb implements ActivityWorkflowMapper {
        // 学习点: FakeDb 不连接 PostgreSQL，只返回固定数据并记录 INSERT/UPDATE 次数。
        private final Map<String, Object> activity;
        private final List<String> updates = new ArrayList<>();
        private final Map<String,Map<String,Object>> planTasks=new HashMap<>();
        private final Map<String, Map<String, Object>> reminders = new HashMap<>();
        private int formInserts;
        private String formFieldsJson;
        private boolean failForm;
        private int taskInserts;
        private int reminderInserts;

        private FakeDb(Map<String, Object> activity) {
            this.activity = activity;
        }

        @Override public Map<String, Object> findActivityRow(String activityId) {
            return activity;
        }

        @Override public void markRunning(String activityId) {
            updates.add("running:" + activityId);
        }

        @Override public void markReady(String activityId) {
            updates.add("ready:" + activityId);
        }

        @Override public void markFailed(String activityId) {
            updates.add("failed:" + activityId);
        }

        @Override public Map<String, Object> findScopeRow(String activityId) {
            return Map.of("class_id", "c1", "organization_id", "org-1");
        }

        @Override public List<Map<String, Object>> listAssignees(String classId) {
            return List.of(Map.of("account_id", "acct-1", "display_name", "Alice"));
        }

        @Override public void savePlan(String title, String plan, String activityId) {
            activity.put("title", title); activity.put("plan_json", plan);
        }

        @Override public void markWaiting(String activityId) {}

        @Override public void insertForm(String id, String activityId, String title, String fields, String now) {
            if (failForm) throw com.activityassistant.support.ApiException.badRequest("暂时无法创建表单");
            formInserts++; formFieldsJson = fields;
        }

        @Override public Map<String, Object> findTaskRow(String activityId, String planKey) {
            return planTasks.get(planKey);
        }

        @Override public List<Map<String, Object>> listLegacyTasks(String activityId, String title, String accountId) {
            return List.of();
        }

        @Override public void insertTask(String id, String activityId, String title, String assignee, String now, String description, String deadline, String priority, String planKey, String reason) {
            taskInserts++; planTasks.put(planKey, Map.of("id", id));
        }

        @Override public void assignTask(String id, String accountId) {}

        @Override public void linkPlanKey(String planKey, String id) {}

        @Override public void insertMessage(String id, String recipient, String content, String now, String accountId) {}

        @Override public void insertDependency(String taskId, String dependencyId) {}

        @Override public Map<String, Object> findReminderRow(String activityId, String time) {
            return reminders.get(time);
        }

        @Override public void insertReminder(String id, String activityId, String message, String time, String now) {
            reminderInserts++; reminders.put(time, Map.of("id", id));
        }

        @Override public Map<String, Object> findChannelRow(String activityId) {
            return Map.of("class_id", "c1");
        }

        @Override public Map<String, Object> findOriginalDeliveryRow(String key) {
            return null;
        }

        @Override public Map<String, Object> findOrganizationRow(String activityId) {
            return Map.of("organization_id", "org-1");
        }

        @Override public List<Map<String, Object>> listPriorAssignees(String activityId, String title, String assignee) {
            return List.of();
        }

        @Override public Map<String, Object> findWorkflowRow(String activityId) {
            return null;
        }
    }

    private static final class FakeAgentRuns extends AgentRunService {
        // 学习点: FakeAgentRuns 把状态调用转换成事件列表，用来检查 start/phase/complete 的顺序。
        private final List<String> events = new ArrayList<>();
        private Map<String, Object> run;

        private FakeAgentRuns() {
            super(null, null);
        }

        @Override
        public void start(String refId) {
            events.add("start");
        }

        @Override
        public void phase(String refId, String phase) {
            events.add("phase:" + phase);
        }

        @Override
        public void planned(String refId, Object plan) {
            events.add("planned");
        }

        @Override
        public void complete(String refId, Object result) {
            events.add("complete");
        }

        @Override
        public void fail(String refId, Exception exception) {
            events.add("fail");
        }

        @Override
        public Map<String, Object> byRef(String kind, String refId) {
            return run;
        }
    }

    private static final class FakeAiClient extends AiClient {
        // 学习点: FakeAiClient 不访问 AI 服务，直接返回样例方案，并统计 plan 被调用了几次。
        private final JsonNode plan;
        private final List<String> inputs = new ArrayList<>();
        private int planCalls;

        private FakeAiClient(AppProperties properties, JsonNode plan) {
            super(RestClient.builder(), properties);
            this.plan = plan;
        }

        @Override
        public JsonNode plan(String rawInput, List<Map<String, Object>> availableAssignees, String organizationId) {
            planCalls += 1;
            inputs.add(rawInput);
            assertThat(rawInput).startsWith("plan a welcome event");
            assertThat(availableAssignees).containsExactly(Map.of("account_id", "acct-1", "display_name", "Alice"));
            assertThat(organizationId).isEqualTo("org-1");
            return plan;
        }
    }

    private static final class FakeClassNotificationService extends ClassNotificationService {
        // 只记录群聊内容，检查同一任务的重试不会重复通知。
        private final List<String> sentContents = new ArrayList<>();

        private FakeClassNotificationService() {
            super(null, null, null, null);
        }
        @Override
        public Map<String, Object> activity(String activity, String room, String content, String kind, String key) {
            sentContents.add(content);
            return Map.of("id", "chat-1");
        }
    }

    private static final class FakeJournal extends ExecutionJournal {
        // 学习点: FakeJournal 用内存 Map 代替数据库，保存幂等结果并记录步骤顺序。
        private final List<Entry> entries = new ArrayList<>();
        private final List<String> statuses = new ArrayList<>();
        private final Map<String, Map<String, Object>> saved = new HashMap<>();

        private FakeJournal() {
            super(null, null);
        }

        @Override
        public Map<String, Object> find(String key, String tool) {
            return saved.get(key);
        }

        @Override
        public void save(String key, String tool, Map<String, Object> result) {
            saved.put(key, result);
        }

        @Override
        public void record(String activityId, String phase, String step, String status, String detail,
                           String idempotencyKey, Object input, Object output, String error) {
            entries.add(new Entry(step, idempotencyKey));
            statuses.add(step + ":" + status);
        }

        private List<String> steps() {
            return entries.stream().map(Entry::step).toList();
        }

        private List<String> keys() {
            return entries.stream().map(Entry::key).toList();
        }

        private record Entry(String step, String key) {
        }
    }
}
