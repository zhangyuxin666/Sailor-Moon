package com.activityassistant.controller;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.service.ClassActionsService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

import static com.activityassistant.controller.AuthController.required;

@RestController
@RequestMapping("/auth/workspace/{org}/classes/{classId}")
public class ClassActionsController {
    private final ClassActionsService actions;

    public ClassActionsController(ClassActionsService actions) {
        this.actions = actions;
    }

    @GetMapping("/members")
    Map<String,Object> members(Authentication auth, @PathVariable String org, @PathVariable String classId) {
        return actions.members(required(auth), org, classId);
    }

    @GetMapping("/invite")
    ResponseEntity<Map<String,Object>> invitation(Authentication auth, @PathVariable String org, @PathVariable String classId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(actions.invitation(required(auth), org, classId));
    }

    @PostMapping("/invite")
    Map<String,Object> changeInvitation(Authentication auth, @PathVariable String org, @PathVariable String classId,
                                        @RequestParam boolean enabled) {
        return actions.changeInvitation(required(auth), org, classId, enabled);
    }

    @PostMapping("/students")
    Map<String,Object> addStudent(Authentication auth, @PathVariable String org, @PathVariable String classId,
                                  @Valid @RequestBody ApiModels.RosterMember body) {
        return actions.addStudent(required(auth), org, classId, body);
    }

    @GetMapping("/todos/publish-options")
    Map<String,Object> publishOptions(Authentication auth, @PathVariable String org, @PathVariable String classId) {
        return actions.publishOptions(required(auth), org, classId);
    }

    @PostMapping("/todos")
    Map<String,Object> publishAssignment(Authentication auth, @PathVariable String org, @PathVariable String classId,
                                         @Valid @RequestBody ApiModels.TodoCreateRequest body) {
        return actions.publishAssignment(required(auth), org, classId, body);
    }

    @GetMapping("/todos")
    Map<String,Object> assignments(Authentication auth, @PathVariable String org, @PathVariable String classId) {
        return actions.assignments(required(auth), org, classId);
    }

    @GetMapping("/todos/{todoId}")
    Map<String,Object> assignment(Authentication auth, @PathVariable String org, @PathVariable String classId,
                                  @PathVariable String todoId) {
        return actions.assignment(required(auth), org, classId, todoId);
    }

    @GetMapping("/todos/{todoId}/submissions/{accountId}/file")
    ResponseEntity<ByteArrayResource> submission(Authentication auth, @PathVariable String org,
                                                 @PathVariable String classId, @PathVariable String todoId,
                                                 @PathVariable String accountId) {
        return ClassroomController.downloadResponse(actions.submission(required(auth), org, classId, todoId, accountId));
    }

    public record Notice(@NotBlank @Size(max=120) String title, @NotBlank @Size(max=4000) String content) {}

    @PostMapping("/notices")
    Map<String,Object> publishNotice(Authentication auth, @PathVariable String org, @PathVariable String classId,
                                     @Valid @RequestBody Notice body) {
        return actions.publishNotice(required(auth), org, classId, body.title(), body.content());
    }
}
