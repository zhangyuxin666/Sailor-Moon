// 提供草案生成、创建、列表、编辑和发布接口。

package com.activityassistant.controller;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.service.AgentDraftService;
import com.activityassistant.support.ApiException;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

@RestController
public class AgentController {
    private final AgentDraftService drafts;

    public AgentController(AgentDraftService drafts) {
        this.drafts = drafts;
    }

    @PostMapping("/agent/drafts")
    Map<String, Object> create(Authentication authentication, @Valid @RequestBody ApiModels.AgentRequest body) {
        return drafts.create(AuthController.required(authentication), body.classId(), body.text());
    }

    @PostMapping(value = "/agent/drafts/activities/generate", consumes = MediaType.APPLICATION_JSON_VALUE)
    Map<String, Object> generateActivity(Authentication authentication, @Valid @RequestBody ApiModels.AgentRequest body) {
        return drafts.generateActivity(AuthController.required(authentication), body.classId(), body.text());
    }

    @PostMapping(value = "/agent/drafts/activities/generate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Map<String, Object> generateActivityWithDocument(Authentication authentication,
                                                     @RequestParam("class_id") String classId,
                                                     @RequestParam String text,
                                                     @RequestParam("document") List<MultipartFile> documents) {
        var account = AuthController.required(authentication);
        if (documents.size() != 1) throw ApiException.badRequest("请上传 1 个参考文档");
        return drafts.generateActivity(account, classId, text, documents.getFirst());
    }

    @PostMapping("/agent/drafts/activities")
    Map<String, Object> createManualActivity(Authentication authentication,
                                             @Valid @RequestBody ApiModels.ManualActivityDraftRequest body) {
        return drafts.createManualActivity(AuthController.required(authentication), body.classId(), body.draft());
    }

    @GetMapping("/agent/drafts")
    Map<String, Object> list(Authentication authentication) {
        return Map.of("drafts", drafts.list(AuthController.required(authentication)));
    }

    @GetMapping("/agent/drafts/activities")
    Map<String, Object> activityDrafts(Authentication authentication) {
        return Map.of("drafts", drafts.listActivityDrafts(AuthController.required(authentication)));
    }

    @GetMapping("/agent/drafts/{id}")
    Map<String, Object> get(Authentication authentication, @PathVariable String id) {
        return drafts.get(AuthController.required(authentication), id);
    }

    @PutMapping("/agent/drafts/{id}")
    Map<String, Object> update(Authentication authentication, @PathVariable String id,
                               @Valid @RequestBody ApiModels.AgentDraftUpdateRequest body) {
        return drafts.update(AuthController.required(authentication), id, body.draft());
    }

    @PostMapping("/agent/drafts/{id}/publish")
    Map<String, Object> publish(Authentication authentication, @PathVariable String id) {
        return drafts.publish(AuthController.required(authentication), id);
    }
}
