package com.activityassistant.controller;

import com.activityassistant.mapper.BehaviorMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.activityassistant.service.ActivityEnrollmentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** 参与者主动浏览活动；列表和详情均在 SQL 中校验账号、班级和组织范围。 */
@RestController
@RequestMapping("/discovery/activities")
public class ActivityDiscoveryController {
    private final BehaviorMapper mapper;
    private final ActivityEnrollmentService enrollment;

    public ActivityDiscoveryController(BehaviorMapper mapper, ActivityEnrollmentService enrollment) { this.mapper = mapper; this.enrollment=enrollment; }

    private AccountPrincipal participant(Authentication auth) {
        AccountPrincipal account = AuthController.required(auth);
        if (!"participant".equals(account.role())) throw ApiException.forbidden("仅参与者可以使用发现活动");
        return account;
    }

    @GetMapping
    Map<String, Object> list(Authentication auth) {
        return Map.of("activities", mapper.discoveryActivities(participant(auth).id()));
    }

    @GetMapping("/{id}")
    Map<String, Object> detail(Authentication auth, @PathVariable String id) {
        var activity = mapper.discoveryActivity(participant(auth).id(), id);
        if (activity == null) throw ApiException.notFound("活动不存在或当前不可查看");
        return activity;
    }

    public record EnrollmentRequest(@NotBlank String requestId, @NotBlank @Size(max=120) String name,
                                    @NotBlank @Size(max=255) String contact, Map<String,Object> extra) {}

    @GetMapping("/{id}/enrollment")
    Map<String,Object> enrollment(Authentication auth, @PathVariable String id) { return enrollment.state(id,participant(auth)); }

    @PostMapping("/{id}/enrollment")
    Map<String,Object> join(Authentication auth, @PathVariable String id, @Valid @RequestBody EnrollmentRequest body) {
        return enrollment.join(id,participant(auth),body.requestId(),body.name(),body.contact(),body.extra());
    }

    @DeleteMapping("/{id}/enrollment/{registrationId}")
    Map<String,Object> cancel(Authentication auth, @PathVariable String id, @PathVariable long registrationId) {
        return enrollment.cancel(id,registrationId,participant(auth));
    }
}
