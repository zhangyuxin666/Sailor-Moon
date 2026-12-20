// 提供活动创建、详情、运行、公开表单、任务状态与日历等接口。

package com.activityassistant.controller;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.ActivityService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
public class ActivityController {
    private final ActivityService activities;

    public ActivityController(ActivityService activities) {
        this.activities = activities;
    }

    @PostMapping("/activities")
    ResponseEntity<Map<String, Object>> create(Authentication authentication,
                                                @Valid @RequestBody ApiModels.ActivityCreateRequest body) {
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(activities.create(AuthController.required(authentication), body.text(),
                        body.notifyClass() == null || body.notifyClass(), body.classId()));
    }

    @GetMapping("/portal/activities")
    Map<String, Object> list(Authentication authentication) {
        return Map.of("activities", activities.list(AuthController.required(authentication)));
    }

    public record PublicStatusRequest(@NotNull @Size(max=40) String code,
                                      @NotBlank String revision, String version) {}

    @PatchMapping("/activities/{activityId}/public-status")
    public void updatePublicStatus(Authentication authentication, @PathVariable String activityId,
                                   @Valid @RequestBody PublicStatusRequest body) {
        activities.updatePublicStatus(activityId,AuthController.required(authentication),body.code(),body.revision(),body.version());
    }

    @PostMapping("/activities/{activityId}/messages")
    Map<String, Object> message(Authentication authentication, @PathVariable String activityId,
                                @Valid @RequestBody ApiModels.ActivityMessageRequest body) {
        return activities.sendManual(activityId, AuthController.required(authentication), body.content(), body.requestId());
    }

    @GetMapping("/public/forms/{formId}")
    Map<String, Object> publicForm(@PathVariable String formId) {
        return activities.publicForm(formId);
    }

    @PostMapping("/forms/{formId}/registrations")
    Map<String, Object> register(@PathVariable String formId,
                                 @Valid @RequestBody ApiModels.RegistrationRequest body) {
        return activities.registration(formId, body.name(), body.contact(), body.extra(), body.requestId(), body.cancellationToken());
    }

    @GetMapping("/runs/{runId}")
    Map<String, Object> run(Authentication authentication, @PathVariable String runId) {
        return activities.run(runId, AuthController.required(authentication).username());
    }

    @PostMapping("/runs/{runId}/input")
    Map<String, Object> input(Authentication authentication, @PathVariable String runId,
                              @Valid @RequestBody ApiModels.RunInputRequest body) {
        AccountPrincipal account = AuthController.required(authentication);
        return activities.saveRunInput(runId, account.username(), body.input());
    }

    @PostMapping("/runs/{runId}/resume")
    Map<String, Object> resume(Authentication authentication, @PathVariable String runId) {
        AccountPrincipal account = AuthController.required(authentication);
        return activities.resumeRun(runId, account.username());
    }

    @GetMapping("/activities/{activityId}")
    Map<String, Object> activity(Authentication authentication, @PathVariable String activityId) {
        return activities.detail(activityId, AuthController.required(authentication).username());
    }

    @GetMapping("/activities/{activityId}/form-stats")
    Map<String, Object> stats(Authentication authentication, @PathVariable String activityId) {
        return activities.formStats(activityId, AuthController.required(authentication).username());
    }

    @PostMapping("/reminders/{reminderId}/cancel")
    Map<String, Object> cancel(Authentication authentication, @PathVariable String reminderId) {
        return activities.cancelReminder(reminderId, AuthController.required(authentication).username());
    }

    @PatchMapping("/tasks/{taskId}")
    Map<String, Object> updateTask(Authentication authentication, @PathVariable String taskId,
                                   @Valid @RequestBody ApiModels.TaskUpdateRequest body) {
        return activities.updateTask(taskId, body.status(), AuthController.required(authentication));
    }

    @GetMapping(value = "/activities/{activityId}/calendar.ics", produces = "text/calendar;charset=UTF-8")
    ResponseEntity<byte[]> calendar(Authentication authentication, @PathVariable String activityId) {
        String ics = activities.calendar(activityId, AuthController.required(authentication).username());
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/calendar;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"activity.ics\"")
                .body(ics.getBytes(StandardCharsets.UTF_8));
    }
}
