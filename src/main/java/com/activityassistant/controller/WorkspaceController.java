package com.activityassistant.controller;

import com.activityassistant.security.*;
import com.activityassistant.service.ContactService;
import com.activityassistant.service.WorkspaceService;
import com.activityassistant.service.WorkspaceService.*;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/auth/workspace")
public class WorkspaceController {
    private final WorkspaceService service;
    private final ContactService contacts;

    public WorkspaceController(WorkspaceService service, ContactService contacts) {
        this.service = service;
        this.contacts = contacts;
    }

    @GetMapping
    public Map<String,Object> menu(@AuthenticationPrincipal AccountPrincipal actor) {
        return service.navigation(actor);
    }

    @GetMapping("/{org}/roles")
    public Map<String,Object> roles(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org) {
        return service.roles(actor,org);
    }

    @PostMapping("/{org}/roles")
    @Audited("workspace.role.save")
    public void saveRole(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                         @Valid @RequestBody Role body) {
        service.saveRole(actor,org,body);
    }

    @DeleteMapping("/{org}/roles/{role}")
    @Audited("workspace.role.delete")
    public void deleteRole(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                           @PathVariable String role) {
        service.deleteRole(actor,org,role);
    }

    @PostMapping("/{org}/grant")
    @Audited("workspace.role.assign")
    public void assign(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                       @Valid @RequestBody Grant body) {
        service.assign(actor,org,body);
    }

    @GetMapping("/{org}/classes")
    public List<Map<String,Object>> classes(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org) {
        return service.classes(actor,org);
    }

    @GetMapping("/{org}/activities")
    public List<Map<String,Object>> activities(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org) {
        return service.activities(actor,org);
    }

    @GetMapping("/{org}/dictionary")
    public List<Map<String,Object>> dictionary(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org) {
        return service.dictionary(actor,org);
    }

    @PostMapping("/{org}/dictionary")
    @Audited("workspace.dictionary.save")
    public void saveEntry(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                          @Valid @RequestBody Entry body) {
        service.addEntry(actor,org,body);
    }

    @PutMapping("/{org}/dictionary")
    @Audited("workspace.dictionary.edit")
    public void editEntry(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                          @Valid @RequestBody Entry body) {
        service.editEntry(actor,org,body);
    }

    @DeleteMapping("/{org}/dictionary/{code}")
    @Audited("workspace.dictionary.delete")
    public void deleteEntry(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                            @PathVariable String code, @RequestParam(required=false) UUID version) {
        service.deleteEntry(actor,org,code,version);
    }

    public record Contact(String encrypted, @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero Long version) {}

    @GetMapping("/contact")
    public Map<String,Object> contact(@AuthenticationPrincipal AccountPrincipal actor) throws java.security.GeneralSecurityException {
        return contacts.read(actor);
    }

    @PostMapping("/contact")
    @Audited("workspace.contact.save")
    public void contact(@AuthenticationPrincipal AccountPrincipal actor, @Valid @RequestBody Contact body) {
        contacts.save(actor,body.version(),body.encrypted());
    }
}
