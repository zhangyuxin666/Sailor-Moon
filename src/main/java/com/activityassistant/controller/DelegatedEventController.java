package com.activityassistant.controller;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.DelegatedEventService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/auth/workspace/{org}/classes/{classId}/events")
public class DelegatedEventController {
    private final DelegatedEventService events;

    public DelegatedEventController(DelegatedEventService events) {
        this.events = events;
    }

    @GetMapping
    public Map<String, ?> choices(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                   @PathVariable String classId, @RequestParam String permission) {
        return events.choices(actor, org, classId, permission);
    }

    @PostMapping
    public Map<String, ?> publish(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                   @PathVariable String classId, @RequestBody JsonNode input) {
        return events.publish(actor, org, classId, input);
    }

    @PatchMapping("/{id}")
    public Map<String, ?> edit(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                @PathVariable String classId, @PathVariable String id, @RequestBody JsonNode input) {
        return events.edit(actor, org, classId, id, input);
    }

    @GetMapping("/{id}/check-ins")
    public Map<String, ?> roster(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                  @PathVariable String classId, @PathVariable String id) {
        return events.roster(actor, org, classId, id);
    }

    @PostMapping("/{id}/check-ins")
    public Map<String, ?> checkIn(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                   @PathVariable String classId, @PathVariable String id, @RequestBody JsonNode input) {
        return events.checkIn(actor, org, classId, id, input);
    }

    @GetMapping("/{id}/feedback")
    public Map<String, ?> feedback(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                    @PathVariable String classId, @PathVariable String id) {
        return events.feedback(actor, org, classId, id);
    }
}
