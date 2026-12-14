// 提供仅管理者可查看的数据库分流状态。

package com.activityassistant.controller;

import com.activityassistant.service.DatabaseHealthService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import java.util.Map;

@RestController
public class DatabaseRoutingController {
    private final DatabaseHealthService database;

    public DatabaseRoutingController(DatabaseHealthService database) {
        this.database = database;
    }

    @GetMapping("/cluster/database")
    public Map<String, Object> database(Authentication authentication) {
        return database.routingStatus(AuthController.required(authentication));
    }
}
