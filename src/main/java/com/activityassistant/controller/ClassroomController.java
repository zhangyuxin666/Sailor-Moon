// 提供班级、成员、Excel 导入、作业和提交接口。

package com.activityassistant.controller;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.service.ClassroomService;
import com.activityassistant.support.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
public class ClassroomController {
    private final ClassroomService classroom;

    public ClassroomController(ClassroomService classroom) {
        this.classroom = classroom;
    }

    @GetMapping("/portal/dashboard")
    Map<String, Object> dashboard(Authentication authentication) {
        return classroom.dashboard(AuthController.required(authentication));
    }

    @PostMapping("/classes")
    Map<String, Object> createClass(Authentication authentication,
                                    @Valid @RequestBody ApiModels.ClassCreateRequest body) {
        return classroom.createClass(AuthController.required(authentication), body.name());
    }

    @PostMapping("/classes/{classId}/students")
    Map<String,Object> addStudent(Authentication auth, @PathVariable String classId,
                                  @Valid @RequestBody ApiModels.RosterMember body) {
        return classroom.addStudent(AuthController.required(auth),classId,body);
    }

    @GetMapping("/classes/{classId}/invite")
    ResponseEntity<Map<String,Object>> invite(Authentication auth, @PathVariable String classId) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(classroom.invitation(AuthController.required(auth),classId));
    }

    @PostMapping("/classes/{classId}/invite")
    Map<String,Object> changeInvite(Authentication auth, @PathVariable String classId,@RequestParam boolean enabled) {
        return classroom.changeInvitation(AuthController.required(auth),classId,enabled);
    }

    public record JoinRequest(@jakarta.validation.constraints.NotBlank @Size(max=20) String code,
                              @Size(max=32) String classId) {}

    @PostMapping("/classes/join")
    Map<String,Object> join(Authentication auth, @Valid @RequestBody JoinRequest body) {
        return classroom.joinByCode(AuthController.required(auth),body.code(),body.classId());
    }

    @PostMapping("/classes/{classId}/members")
    Map<String, Object> importMembers(Authentication authentication, @PathVariable String classId,
                                      @Valid @RequestBody ApiModels.RosterImportRequest body) {
        return classroom.importRoster(AuthController.required(authentication), classId, body.members());
    }

    @GetMapping("/classes/{classId}/members")
    Map<String, Object> members(Authentication authentication, @PathVariable String classId) {
        return Map.of("members", classroom.classMembers(AuthController.required(authentication), classId));
    }

    @GetMapping("/classes/member-template.xlsx")
    ResponseEntity<ClassPathResource> memberTemplate() {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("班级成员导入模板.xlsx", StandardCharsets.UTF_8).build().toString())
                .body(new ClassPathResource("templates/class_roster_template.xlsx"));
    }

    @PostMapping(value = "/classes/{classId}/members/import-excel", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String, Object> importExcel(Authentication authentication, @PathVariable String classId,
                                    @RequestPart("file") MultipartFile file) throws IOException {
        if (file.getOriginalFilename() == null || !file.getOriginalFilename().toLowerCase().endsWith(".xlsx"))
            throw ApiException.badRequest("请上传 .xlsx 格式的 Excel 文件");
        return classroom.importRosterExcel(AuthController.required(authentication), classId, file.getBytes());
    }

    @PostMapping("/classes/{classId}/todos")
    Map<String, Object> createTodo(Authentication authentication, @PathVariable String classId,
                                   @Valid @RequestBody ApiModels.TodoCreateRequest body) {
        return classroom.createTodo(AuthController.required(authentication), classId, body);
    }

    @GetMapping("/todos/{todoId}")
    Map<String, Object> todo(Authentication authentication, @PathVariable String todoId) {
        return classroom.todoDetail(AuthController.required(authentication), todoId);
    }

    @PostMapping(value = "/todos/{todoId}/submit", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String, Object> submit(Authentication authentication, @PathVariable String todoId,
                               @RequestParam(defaultValue = "") String note,
                               @RequestParam(value = "file_id", required = false) String fileId,
                               @RequestPart(value = "file", required = false) MultipartFile file) throws IOException {
        if (fileId != null && !fileId.isBlank()) {
            if (file != null && !file.isEmpty()) throw com.activityassistant.support.ApiException.badRequest("请选择一种附件提交方式");
            return classroom.submitUploaded(AuthController.required(authentication), todoId, note, fileId);
        }
        return classroom.submit(AuthController.required(authentication), todoId, note,
                file == null ? null : file.getOriginalFilename(), file == null || file.isEmpty() ? null : file.getBytes());
    }

    @PostMapping("/todos/{todoId}/remind")
    Map<String, Object> remind(Authentication authentication, @PathVariable String todoId) {
        return classroom.remindMissing(AuthController.required(authentication), todoId, false);
    }

    @PostMapping("/todos/{todoId}/reminders")
    Map<String, Object> schedule(Authentication authentication, @PathVariable String todoId,
                                 @Valid @RequestBody ApiModels.TodoReminderRequest body) {
        return classroom.scheduleReminder(AuthController.required(authentication), todoId, body.remindAt());
    }

    @GetMapping("/todos/{todoId}/submissions/{accountId}/file")
    ResponseEntity<ByteArrayResource> download(Authentication authentication, @PathVariable String todoId,
                                                @PathVariable String accountId) {
        return downloadResponse(classroom.downloadSubmission(AuthController.required(authentication), todoId, accountId));
    }

    static ResponseEntity<ByteArrayResource> downloadResponse(ClassroomService.SubmissionDownload file) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.filename(), StandardCharsets.UTF_8).build().toString())
                .body(new ByteArrayResource(file.content()));
    }
}
