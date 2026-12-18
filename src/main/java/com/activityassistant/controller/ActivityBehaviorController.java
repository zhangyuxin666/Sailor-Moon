// 接收浏览、停留、分享等行为及查询个人兴趣概况。

package com.activityassistant.controller;

import com.activityassistant.service.ActivityBehaviorService;
import com.fasterxml.jackson.annotation.JsonAlias;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/behavior")
public class ActivityBehaviorController {
    private final ActivityBehaviorService behavior;

    public ActivityBehaviorController(ActivityBehaviorService behavior) {
        this.behavior = behavior;
    }

    record Event(@JsonAlias("eventId") UUID eventId,
                 @JsonAlias("activityId") String activityId,
                 @JsonAlias("eventType") String eventType,
                 @JsonAlias("durationMs") Integer durationMs) {}

    // 接收前端事件，账号从认证上下文获取。
    @PostMapping("/events")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void record(Authentication auth, @RequestBody Event event) {
        behavior.record(AuthController.required(auth).id(), event.eventId(), event.activityId(),
                event.eventType(), event.durationMs());
    }

    // 返回当前用户的兴趣特征与推荐结果。
    @GetMapping("/overview")
    Map<String, Object> overview(Authentication auth) {
        return behavior.overview(AuthController.required(auth).id());
    }
}
