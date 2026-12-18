// 提供报名设置、取消、改期、任务管理、变更记录和站内通知接口。

package com.activityassistant.controller;

import com.activityassistant.service.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
public class ManagementController {
    private final ActivityManagementService activities;
    private final RegistrationService registrations;
    private final TaskManagementService tasks;
    private final ManagementQueries queries;

    public ManagementController(ActivityManagementService activities, RegistrationService registrations,
                                TaskManagementService tasks, ManagementQueries queries) {
        this.activities = activities;
        this.registrations = registrations;
        this.tasks = tasks;
        this.queries = queries;
    }
    @GetMapping("/notifications")
    public Map<String,Object> notifications(Authentication auth) {
        return Map.of("notifications", queries.notifications(AuthController.required(auth).id()));
    }
    @PutMapping("/activities/{id}/registration-settings")
    public Map<String,Object> settings(Authentication auth,@PathVariable String id,@RequestBody JsonNode input){return registrations.settings(id,AuthController.required(auth),input);}
    @PostMapping("/forms/{formId}/registrations/{registrationId}/receipt")
    public Map<String,Object> receipt(@PathVariable String formId,@PathVariable long registrationId,@RequestBody JsonNode input){return registrations.receipt(formId,registrationId,input.path("cancellation_token").asText());}
    @PostMapping("/activities/{id}/registrations/{registrationId}/cancel")
    public Map<String,Object> cancelRegistration(Authentication auth,@PathVariable String id,@PathVariable long registrationId,@RequestBody JsonNode input){return registrations.cancelByOwner(id,registrationId,AuthController.required(auth),input);}
    @PostMapping("/forms/{formId}/registrations/{registrationId}/cancel")
    public Map<String,Object> withdraw(@PathVariable String formId,@PathVariable long registrationId,@RequestBody JsonNode input){return registrations.cancel(formId,registrationId,input.path("cancellation_token").asText());}
    @PostMapping("/activities/{id}/cancel")
    public Map<String,Object> cancel(Authentication auth,@PathVariable String id,@RequestBody JsonNode input){return activities.cancel(id,AuthController.required(auth),input);}
    @PostMapping("/runs/{runId}/cancel")
    public Map<String,Object> cancelRun(Authentication auth,@PathVariable String runId,@RequestBody JsonNode input){
        return activities.cancelRun(runId, AuthController.required(auth), input);
    }
    @PostMapping("/activities/{id}/reschedule")
    public Map<String,Object> reschedule(Authentication auth,@PathVariable String id,@RequestBody JsonNode input){return activities.reschedule(id,AuthController.required(auth),input);}
    @GetMapping("/activities/{id}/changes")
    public Map<String,Object> changes(Authentication auth,@PathVariable String id){return Map.of("changes",activities.changes(id,AuthController.required(auth)));}
    @PostMapping("/activities/{id}/changes/{changeId}/retry")
    public Map<String,Object> retry(Authentication auth,@PathVariable String id,@PathVariable String changeId){return activities.retry(id,changeId,AuthController.required(auth));}
    @GetMapping("/activities/{id}/task-management")
    public Map<String,Object> taskView(Authentication auth,@PathVariable String id){return tasks.view(id,AuthController.required(auth));}
    @PostMapping("/activities/{id}/tasks")
    public Map<String,Object> createTask(Authentication auth,@PathVariable String id,@RequestBody JsonNode input){return tasks.save(id,null,AuthController.required(auth),input);}
    @PutMapping("/activities/{id}/tasks/{taskId}")
    public Map<String,Object> editTask(Authentication auth,@PathVariable String id,@PathVariable String taskId,@RequestBody JsonNode input){return tasks.save(id,taskId,AuthController.required(auth),input);}
}
