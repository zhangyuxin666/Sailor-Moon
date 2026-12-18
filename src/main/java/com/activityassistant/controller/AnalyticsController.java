// 提供大屏概览查询与 SSE 订阅接口。

package com.activityassistant.controller;

import com.activityassistant.service.AnalyticsService;
import com.activityassistant.service.AnalyticsStreamService;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Map;

/** 数据大屏接口。身份从登录会话获取，不信任客户端传入组织信息。 */
@RestController
@RequestMapping("/analytics")
public class AnalyticsController {
    private final AnalyticsService analytics;
    private static final Logger log = LoggerFactory.getLogger(AnalyticsController.class);
    private final AnalyticsStreamService stream;

    public AnalyticsController(AnalyticsService analytics, AnalyticsStreamService stream) {
        this.analytics = analytics;
        this.stream = stream;
    }

    // 普通 HTTP 查询：首次加载及 SSE 异常后的轮询均使用此接口。
    @GetMapping("/overview")
    Map<String, Object> overview(Authentication authentication,
                                 @RequestParam(defaultValue = "30") int days,
                                 @RequestParam(name = "class_id", required = false) String classId) {
        log.info("Analytics overview requested, days={}", days);
        return analytics.overview(AuthController.required(authentication), days, classId);
    }

    /** SSE 长连接：订阅后先推当前快照，数据变化后推新快照；异常时前端降级轮询。 */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(Authentication authentication,
                      @RequestParam(defaultValue = "30") int days,
                      @RequestParam(name = "class_id", required = false) String classId) {
        int safeDays = days == 7 || days == 30 || days == 90 ? days : 30;
        String safeClass = classId == null || classId.isBlank() ? null : classId;
        return stream.subscribe(AuthController.required(authentication), safeDays, safeClass);
    }
}
