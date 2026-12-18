// 处理班级、名册、成员、待办作业、提交和权限。

package com.activityassistant.service;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.entity.SubmissionFile;
import com.activityassistant.mapper.ClassroomSubmissionMapper;
import com.activityassistant.config.AppProperties;
import com.activityassistant.mapper.ClassroomMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class ClassroomService {
    private DeliveryLogService deliveryLog;
    @org.springframework.beans.factory.annotation.Autowired
    public void deliveryLog(DeliveryLogService service){this.deliveryLog=service;}
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".txt", ".zip", ".png", ".jpg", ".jpeg");

    private final ClassroomMapper classroomData;
    private final ClassroomSubmissionMapper submissions;
    private final AuthService auth;
    private final AuditService audits;
    private final StorageService storage;
    private final QqService qq;
    private final AppProperties properties;

    public ClassroomService(ClassroomMapper classroomData, ClassroomSubmissionMapper submissions,
                            AuthService auth, AuditService audits, StorageService storage, QqService qq, AppProperties properties) {
        this.classroomData = classroomData;
        this.submissions = submissions;
        this.auth = auth;
        this.audits = audits;
        this.storage = storage;
        this.qq = qq;
        this.properties = properties;
    }

    @Transactional
    public Map<String, Object> createClass(AccountPrincipal account, String name, String groupOpenid) {
        requireManager(account);
        String now = LocalDateTime.now().toString();
        String organizationId = ensureOrganization(account);
        String group = authorizedClassGroup(organizationId, groupOpenid);
        String id = Ids.shortId();
        classroomData.insertClass(id, name.trim(), account.id(), group, now);
        classroomData.linkOrganization(id, organizationId);
        audits.write("class.create", account.id(), organizationId, "class", id, Map.of("name", name.trim()));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id); result.put("name", name.trim()); result.put("qq_group_bound", group != null);
        return result;
    }

    public Map<String, Object> requireClassManager(String classId, AccountPrincipal account) {
        Map<String, Object> classroom = classroomData.findClass(classId)
                .orElseThrow(() -> ApiException.notFound("班级不存在"));
        Map<String, Object> membership = classroomData.findMembership(classId, account.id()).orElse(null);
        if (!account.isManager() || membership == null || !("owner".equals(membership.get("role")) || "manager".equals(membership.get("role"))))
            throw ApiException.forbidden("只能管理自己组织的班级");
        Map<String, Object> result = new LinkedHashMap<>(classroom);
        result.put("organization_id", membership.get("organization_id"));
        return result;
    }

    @Transactional
    public Map<String, Object> newClassQqBindings(AccountPrincipal account) {
        requireManager(account);
        String organizationId = properties.qqConfigured()
                ? ensureOrganization(account) : auth.organizationOf(account.id());
        return qqBindingOptions(account, organizationId);
    }

    private Map<String, Object> qqBindingOptions(AccountPrincipal account, String organizationId) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("groups", qq.authorizedGroups(organizationId));
        result.put("qq_configured", properties.qqConfigured());
        result.put("binding_code", organizationId == null ? null : qq.managerBindingCode(account.username()));
        return result;
    }

    public Map<String, Object> classQqBindings(AccountPrincipal account, String classId) {
        Map<String, Object> classroom = requireClassManager(classId, account);
        String organizationId = String.valueOf(classroom.get("organization_id"));
        Object current = classroom.get("qq_group_openid");
        boolean valid = current != null && qq.isGroupAuthorized(organizationId, String.valueOf(current));
        Map<String, Object> result = qqBindingOptions(account, organizationId);
        result.put("group_openid", valid ? current : null);
        result.put("qq_group_bound", valid);
        result.put("binding_needs_update", current != null && !valid);
        return result;
    }

    @Transactional
    public Map<String, Object> bindClassGroup(AccountPrincipal account, String classId, String groupOpenid) {
        Map<String, Object> classroom = requireClassManager(classId, account);
        String organizationId = String.valueOf(classroom.get("organization_id"));
        String group = authorizedClassGroup(organizationId, groupOpenid);
        classroomData.updateGroup(group, classId);
        audits.write("class.qq_binding_update", account.id(), organizationId, "class", classId,
                Map.of("previous_group", classroom.get("qq_group_openid") == null ? "" : classroom.get("qq_group_openid"),
                        "group_openid", group == null ? "" : group));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("class_id", classId);
        result.put("group_openid", group);
        result.put("qq_group_bound", group != null);
        return result;
    }

    private String authorizedClassGroup(String organizationId, String groupOpenid) {
        if (groupOpenid == null || groupOpenid.isBlank()) return null;
        String group = groupOpenid.trim();
        if (group.length() > 255 || !qq.isGroupAuthorized(organizationId, group))
            throw ApiException.forbidden("只能选择本组织管理者已授权的 QQ 群");
        return group;
    }

    @Transactional
    public Map<String, Object> importRoster(AccountPrincipal account, String classId, List<ApiModels.RosterMember> members) {
        requireManager(account);
        Map<String, Object> classroom = requireClassManager(classId, account);
        if (members == null || members.isEmpty()) throw ApiException.badRequest("请提供要导入的成员");
        if (members.size() > 500) throw ApiException.badRequest("单次最多导入 500 名成员");
        Set<String> usernames = new HashSet<>();
        for (ApiModels.RosterMember item : members) {
            if (item == null || item.username() == null || item.username().isBlank()) {
                throw ApiException.badRequest("成员登录名不能为空");
            }
            if (!usernames.add(item.username().trim())) throw ApiException.badRequest("导入成员的登录名重复");
        }

        // Validate the whole batch before creating accounts or membership rows.
        // Lock existing accounts in a stable order so reset/import cannot race on their ownership.
        String organizationId = String.valueOf(classroom.get("organization_id"));
        Map<String, Map<String, Object>> existingMembers = new HashMap<>();
        for (ApiModels.RosterMember item : members.stream()
                .sorted(java.util.Comparator.comparing(member -> member.username().trim())).toList()) {
            String username = item.username().trim();
            Map<String, Object> member = classroomData.lockAccount(username).orElse(null);
            if (member == null) continue;
            if (!"participant".equals(member.get("role")) || !"active".equals(member.get("status"))) {
                throw ApiException.forbidden("不能复用该已有账号，请使用本组织有效成员或新的登录名");
            }
            List<Map<String, Object>> organizations = classroomData.listOrganizations((String) member.get("id"));
            if (organizations.size() != 1 || !organizationId.equals(organizations.get(0).get("organization_id"))) {
                throw ApiException.forbidden("不能导入其他组织或尚未授权加入本组织的已有账号");
            }
            existingMembers.put(username, member);
        }

        List<Map<String, Object>> created = new ArrayList<>();
        String now = LocalDateTime.now().toString();
        for (ApiModels.RosterMember item : members) {
            String username = item.username().trim();
            Map<String, Object> member = existingMembers.get(username);
            String memberId;
            if (member != null) {
                memberId = String.valueOf(member.get("id"));
            } else {
                memberId = auth.createAccount(username, item.displayName(), item.password(), "participant", item.studentNo());
                classroomData.initializeSecurity(memberId, now);
                classroomData.addParticipant(organizationId, memberId, now);
            }
            classroomData.addClassMember(classId, memberId, now);
            Object displayName = member == null ? item.displayName() : member.get("display_name");
            Object studentNo = member == null ? item.studentNo() : member.get("student_no");
            created.add(Map.of("id", memberId, "username", username, "display_name", displayName,
                    "student_no", studentNo == null ? "" : studentNo));
        }
        audits.write("roster.import", account.id(), String.valueOf(classroom.get("organization_id")), "class", classId, Map.of("count", created.size()));
        return Map.of("count", created.size(), "members", created);
    }

    @Transactional
    public Map<String, Object> importRosterExcel(AccountPrincipal account, String classId, byte[] content) {
        if (content.length > 5 * 1024 * 1024) throw ApiException.badRequest("Excel 文件不能超过 5MB");
        List<ApiModels.RosterMember> members = new ArrayList<>();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            Sheet sheet = workbook.getSheetAt(0);
            DataFormatter formatter = new DataFormatter();
            Row header = sheet.getRow(sheet.getFirstRowNum());
            if (header == null) throw ApiException.badRequest("Excel 文件为空");
            Map<String, Integer> indexes = new HashMap<>();
            for (int i = 0; i < header.getLastCellNum(); i++) indexes.put(formatter.formatCellValue(header.getCell(i)).trim(), i);
            List<String> required = List.of("学号", "姓名", "登录名", "初始密码");
            List<String> missing = required.stream().filter(name -> !indexes.containsKey(name)).toList();
            if (!missing.isEmpty()) throw ApiException.badRequest("缺少必填列：" + String.join("、", missing));
            Set<String> usernames = new HashSet<>();
            for (int rowIndex = header.getRowNum() + 1; rowIndex <= sheet.getLastRowNum(); rowIndex++) {
                Row row = sheet.getRow(rowIndex);
                if (row == null) continue;
                Map<String, String> values = new HashMap<>();
                for (String name : required) values.put(name, formatter.formatCellValue(row.getCell(indexes.get(name))).trim());
                if (values.values().stream().allMatch(String::isBlank)) continue;
                if (values.values().stream().anyMatch(String::isBlank)) throw ApiException.badRequest("第 " + (rowIndex + 1) + " 行存在空白必填项");
                if (!usernames.add(values.get("登录名"))) throw ApiException.badRequest("第 " + (rowIndex + 1) + " 行登录名重复：" + values.get("登录名"));
                members.add(new ApiModels.RosterMember(values.get("登录名"), values.get("姓名"), values.get("学号"), values.get("初始密码")));
                if (members.size() > 500) throw ApiException.badRequest("单次最多导入 500 名成员");
            }
        } catch (ApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw ApiException.badRequest("无法读取 Excel 文件，请使用 .xlsx 格式");
        }
        if (members.isEmpty()) throw ApiException.badRequest("Excel 中没有可导入的成员数据");
        return importRoster(account, classId, members);
    }

    @Transactional
    public Map<String, Object> createTodo(AccountPrincipal account, String classId, ApiModels.TodoCreateRequest body) {
        return createTodo(account, classId, body, true);
    }

    @Transactional
    public Map<String, Object> createTodo(AccountPrincipal account, String classId, ApiModels.TodoCreateRequest body,
                                          boolean publishToQq) {
        requireManager(account);
        String deadline = normalizeTime(body.deadline(), "截止时间格式无效");
        Map<String, Object> classroom = requireClassManager(classId, account);
        String classGroup = publishToQq ? validatedClassGroup(classroom) : null;
        String id = Ids.shortId();
        String now = LocalDateTime.now().toString();
        String kind = body.kind() == null || body.kind().isBlank() ? "homework" : body.kind();
        classroomData.insertTodo(id, classId, account.id(), body.title(), body.description() == null ? "" : body.description(), kind, deadline, now);
        List<Map<String, Object>> members = classroomData.listClassAccounts(classId);
        members.forEach(member -> classroomData.assignTodo(id, member.get("account_id"), now));
        audits.write("todo.create", account.id(), String.valueOf(classroom.get("organization_id")), "todo", id,
                Map.of("title", body.title(), "assigned_count", members.size()));
        if (classGroup != null) {
            String label = "homework".equals(kind) ? "作业" : "待办";
            sendAndRecord(id, classGroup,
                    "【新" + label + "】" + body.title() + "\n截止时间：" + deadline + "\n" +
                            (body.description() == null ? "" : body.description()) + "\n请登录活动管家平台完成提交。", "publish");
        }
        return Map.of("id", id, "title", body.title(), "assigned_count", members.size());
    }

    public Map<String, Object> dashboard(AccountPrincipal account) {
        if (account.isManager()) {
            List<Map<String, Object>> classes = mutable(classroomData.listManagedClasses(account.id()));
            List<Map<String, Object>> todos = new ArrayList<>();
            for (Map<String, Object> classroom : classes) {
                long count = classroomData.countMembers(classroom.get("id"));
                classroom.put("member_count", count);
                List<Map<String, Object>> rows = mutable(classroomData.listClassTodos(classroom.get("id")));
                for (Map<String, Object> todo : rows) {
                    List<Map<String, Object>> counts = classroomData.countTodoStatuses(todo.get("id"));
                    long done = counts.stream().filter(row -> "done".equals(row.get("status"))).mapToLong(row -> ((Number) row.get("count")).longValue()).sum();
                    long total = counts.stream().mapToLong(row -> ((Number) row.get("count")).longValue()).sum();
                    todo.put("done_count", done); todo.put("total_count", total);
                    todos.add(todo);
                }
            }
            return Map.of("role", "manager", "classes", classes, "todos", todos);
        }
        List<Map<String, Object>> todos = classroomData.listAssignedTodos(account.id());
        List<Map<String, Object>> activityTasks = mutable(classroomData.listAssignedTasks(account.id()));
        for (Map<String, Object> item : activityTasks) {
            String eventTime = item.get("created_at").toString();
            try {
                if (item.get("plan_json") != null) eventTime = new com.fasterxml.jackson.databind.ObjectMapper().readTree(item.get("plan_json").toString()).path("event_time").asText(eventTime);
            } catch (Exception ignored) {}
            item.remove("plan_json"); item.put("event_time", eventTime);
        }
        return Map.of("role", "participant", "todos", todos, "activity_tasks", activityTasks);
    }

    public Map<String, Object> todoDetail(AccountPrincipal account, String todoId) {
        Map<String, Object> todo = classroomData.findTodo(todoId)
                .orElseThrow(() -> ApiException.notFound("待办不存在"));
        if (account.isManager()) {
            requireClassManager(String.valueOf(todo.get("class_id")), account);
            return Map.of("todo", todo,
                    "participants", classroomData.listParticipants(todoId),
                    "reminders", classroomData.listReminders(todoId),
                    "deliveries", classroomData.listDeliveries(todoId));
        }
        Map<String, Object> assignment = classroomData.findAssignment(todoId, account.id())
                .orElseThrow(() -> ApiException.forbidden("该待办未分配给你"));
        return Map.of("todo", todo, "assignment", assignment);
    }

    public SubmissionDownload downloadSubmission(AccountPrincipal account, String todoId, String accountId) {
        todoDetail(account, todoId);
        if (!account.isManager() && !account.id().equals(accountId)) {
            throw ApiException.forbidden("只能下载自己的提交文件");
        }
        SubmissionFile file = submissions.findLatestFile(todoId, accountId)
                .orElseThrow(() -> ApiException.notFound("该成员没有上传文件"));
        byte[] content = storage.read(file.storageKey());
        String contentType = file.contentType() == null ? "application/octet-stream" : file.contentType();
        return new SubmissionDownload(file.originalFilename(), contentType, content);
    }

    public record SubmissionDownload(String filename, String contentType, byte[] content) {}

    // 分片上传只创建个人文件；确认提交时才把本人文件绑定到分配给本人的作业。
    @Transactional
    public Map<String, Object> submitUploaded(AccountPrincipal account, String todoId, String note, String fileId) {
        if (account.isManager()) throw ApiException.forbidden("只有参与者可以提交待办");
        if (classroomData.hasAssignment(todoId, account.id()).isEmpty()) throw ApiException.forbidden("该待办未分配给你");
        Map<String, Object> asset = submissions.lockAsset(fileId);
        if (asset == null || !account.id().equals(String.valueOf(asset.get("account_id")))) throw ApiException.forbidden("只能提交本人上传的附件");
        if (asset.get("todo_id") != null && !todoId.equals(String.valueOf(asset.get("todo_id")))) throw ApiException.badRequest("附件已用于其他作业，请重新上传");
        String name = String.valueOf(asset.get("original_filename"));
        String extension = name.contains(".") ? name.substring(name.lastIndexOf('.')).toLowerCase() : "";
        if (!ALLOWED_EXTENSIONS.contains(extension)) throw ApiException.badRequest("不支持该附件类型");
        if (!Files.isRegularFile(storage.pathOf(String.valueOf(asset.get("storage_key"))))) throw ApiException.notFound("附件文件不存在，请重新上传");
        String now = LocalDateTime.now().toString();
        submissions.attach(fileId, todoId);
        classroomData.submitWithFile(note, fileId, name, now, now, todoId, account.id());
        String org = String.valueOf(java.util.Objects.requireNonNull(classroomData.findTodoOrganization(todoId)).get("organization_id"));
        audits.write("todo.submit", account.id(), org, "todo", todoId, Map.of("has_file", true));
        return Map.of("todo_id", todoId, "status", "done", "submitted_at", now);
    }

    @Transactional
    public Map<String, Object> submit(AccountPrincipal account, String todoId, String note, String filename, byte[] content) {
        if (account.isManager()) throw ApiException.forbidden("只有参与者可以提交待办");
        if (classroomData.hasAssignment(todoId, account.id()).isEmpty())
            throw ApiException.forbidden("该待办未分配给你");
        String stored = null;
        String safeName = null;
        if (content != null && filename != null && !filename.isBlank()) {
            if (content.length > properties.uploadMaxMb() * 1024L * 1024L) throw ApiException.badRequest("文件不能超过 " + properties.uploadMaxMb() + "MB");
            safeName = Path.of(filename).getFileName().toString();
            String extension = safeName.contains(".") ? safeName.substring(safeName.lastIndexOf('.')).toLowerCase() : "";
            if (!ALLOWED_EXTENSIONS.contains(extension)) throw ApiException.badRequest("不支持该文件类型");
            // Serialize quota checks across both workers for the same account.
            java.util.Objects.requireNonNull(classroomData.lockQuotaAccount(account.id()));
            long used = classroomData.storageUsed(account.id());
            if (used + content.length > properties.userStorageQuotaMb() * 1024L * 1024L)
                throw ApiException.badRequest("个人存储空间不能超过 " + properties.userStorageQuotaMb() + "MB");
            stored = storage.save(content, safeName, "todos/" + todoId + "/" + account.id());
        }
        String now = LocalDateTime.now().toString();
        if (stored != null) {
            String assetId = Ids.accountId();
            classroomData.submitWithFile(note, assetId, safeName, now, now, todoId, account.id());
            String contentType;
            try { contentType = Files.probeContentType(Path.of(safeName)); } catch (Exception ignored) { contentType = null; }
            classroomData.insertAsset(assetId, todoId, account.id(), stored, safeName, contentType == null ? "application/octet-stream" : contentType, content.length, now);
        } else {
            classroomData.submitNote(note, now, now, todoId, account.id());
        }
        String org = String.valueOf(java.util.Objects.requireNonNull(classroomData.findTodoOrganization(todoId)).get("organization_id"));
        audits.write("todo.submit", account.id(), org, "todo", todoId, Map.of("has_file", stored != null));
        return Map.of("todo_id", todoId, "status", "done", "submitted_at", now);
    }

    @Transactional
    public Map<String, Object> scheduleReminder(AccountPrincipal account, String todoId, String remindAt) {
        requireManager(account);
        Map<String, Object> todo = classroomData.findTodoClass(todoId).orElseThrow(() -> ApiException.notFound("待办不存在"));
        requireClassManager(String.valueOf(todo.get("class_id")), account);
        String time = normalizeTime(remindAt, "提醒时间格式无效");
        Map<String, Object> old = classroomData.findScheduledReminder(todoId, time).orElse(null);
        if (old != null) return old;
        String id = Ids.shortId();
        classroomData.insertReminder(id, todoId, time, LocalDateTime.now().toString());
        return Map.of("id", id, "todo_id", todoId, "remind_at", time, "status", "scheduled");
    }

    public Map<String,Object> remindMissing(AccountPrincipal account,String todoId,boolean scheduled){return remindMissing(account,todoId,scheduled,null);}
    public Map<String, Object> remindMissing(AccountPrincipal account, String todoId, boolean scheduled,String stableKey) {
        Map<String, Object> todo = classroomData.findTodoChannel(todoId)
                .orElseThrow(() -> ApiException.notFound("待办不存在"));
        if (!scheduled) requireClassManager(String.valueOf(todo.get("class_id")), account);
        List<String> names = classroomData.listMissingNames(todoId)
                .stream().map(row -> String.valueOf(row.get("display_name"))).toList();
        if (names.isEmpty()) return Map.of("status", "skipped", "message", "所有人都已完成", "missing", names);
        String classGroup = validatedClassGroup(todo);
        if (classGroup == null) throw ApiException.notFound("班级尚未绑定 QQ 群");
        Map<String, Object> delivery = sendAndRecord(todoId, classGroup,
                "【未完成提醒】" + todo.get("title") + "\n截止时间：" + todo.get("deadline") + "\n以下同学尚未完成：" + String.join("、", names) + "\n请尽快登录活动管家平台提交。",
                scheduled ? "scheduled" : "manual",stableKey);
        if ("failed".equals(delivery.get("status")))
            throw new ApiException(HttpStatus.BAD_GATEWAY, "QQ 消息发送失败：" + delivery.get("error"));
        return Map.of("status", "sent", "missing", names, "delivery", delivery);
    }

    public List<Map<String, Object>> classMembers(AccountPrincipal account, String classId) {
        requireClassManager(classId, account);
        return classroomData.listClassMembers(classId);
    }

    public Map<String,Object> sendAndRecord(String todoId,String groupOpenid,String content,String kind){return sendAndRecord(todoId,groupOpenid,content,kind,null);}
    public Map<String, Object> sendAndRecord(String todoId, String groupOpenid, String content, String kind,String stableKey) {
        String key=stableKey==null?"todo:"+todoId+":"+kind+":"+ActivityGate.hash(content):stableKey;
        var previous=classroomData.findOutbound(key).orElse(null);
        if(previous!=null) {
            if(!groupOpenid.equals(previous.get("group_openid")))throw ApiException.badRequest("提醒渠道已变化，请重新确认通知");
            content=String.valueOf(previous.get("content"));
        }
        if(deliveryLog!=null)deliveryLog.todo(todoId,key,kind,content,"sending",null,null);
        try {
            var result=qq.sendGroup(groupOpenid,content,key);
            if(deliveryLog!=null)deliveryLog.todo(todoId,key,kind,content,"sent",(String)result.get("id"),null);
            return result;
        }catch(RuntimeException error) {
            String state=error instanceof ApiException e&&e.status().value()==409?"unknown":"failed";
            if(deliveryLog!=null)deliveryLog.todo(todoId,key,kind,content,state,null,com.activityassistant.support.PublicErrors.failure(error));
            if("unknown".equals(state))throw error;
            return Map.of("status","failed","error",com.activityassistant.support.PublicErrors.failure(error));
        }
    }

    private String validatedClassGroup(Map<String, Object> classroom) {
        Object group = classroom.get("qq_group_openid");
        if (group == null) return null;
        Object organizationId = classroom.get("organization_id");
        if (organizationId == null || !qq.isGroupAuthorized(String.valueOf(organizationId), String.valueOf(group))) {
            throw ApiException.badRequest("班级 QQ 群绑定已失效，请重新选择本组织授权的群");
        }
        return String.valueOf(group);
    }

    private String ensureOrganization(AccountPrincipal account) {
        String organization = auth.organizationOf(account.id());
        if (organization != null) return organization;
        if (!account.isManager()) throw ApiException.forbidden("账号尚未加入组织");
        classroomData.lockAccount(account.username()).orElseThrow(() -> ApiException.forbidden("管理者账号不可用"));
        organization = auth.organizationOf(account.id());
        if (organization != null) return organization;
        String id = Ids.shortId();
        String now = LocalDateTime.now().toString();
        classroomData.insertOrganization(id, account.username() + " 的组织", account.id(), now);
        classroomData.addOrganizationOwner(id, account.id(), now);
        return id;
    }

    private void requireManager(AccountPrincipal account) {
        if (!account.isManager()) throw ApiException.forbidden("只有管理者可以执行此操作");
    }

    private String normalizeTime(String value, String message) {
        try {
            if (value.endsWith("Z") || value.matches(".*[+-]\\d{2}:\\d{2}$")) return OffsetDateTime.parse(value).toString();
            return LocalDateTime.parse(value).toString();
        } catch (Exception exception) {
            throw ApiException.badRequest(message);
        }
    }


    private List<Map<String, Object>> mutable(List<Map<String, Object>> rows) {
        return rows.stream().map(LinkedHashMap::new).map(row -> (Map<String, Object>) row).toList();
    }
}
