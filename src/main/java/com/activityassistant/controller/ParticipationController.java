// 提供签到、反馈、开放设置及参与统计接口。

package com.activityassistant.controller;
import com.activityassistant.service.ParticipationService;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
@RestController
public class ParticipationController {
 private final ParticipationService service;
 public ParticipationController(ParticipationService service){this.service=service;}
 @GetMapping("/participation/activities") public Map<String,Object> activities(Authentication auth){return service.activities(AuthController.required(auth));}
 @GetMapping("/activities/{id}/participation") public Map<String,Object> management(Authentication auth,@PathVariable String id){return service.management(id,AuthController.required(auth));}
 @GetMapping("/activities/{id}/participation/me") public Map<String,Object> mine(Authentication auth,@PathVariable String id){return service.mine(id,AuthController.required(auth));}
 @PutMapping("/activities/{id}/participation/settings") public Map<String,Object> settings(Authentication auth,@PathVariable String id,@RequestBody JsonNode input){return service.configure(id,AuthController.required(auth),input);}
 // 签到入口：身份取自登录会话，交给 Service 校验并保存签到。
 @PostMapping("/activities/{id}/check-ins") public Map<String,Object> checkIn(Authentication auth,@PathVariable String id,@RequestBody JsonNode input){return service.checkIn(id,AuthController.required(auth),input);}
 @PostMapping("/activities/{id}/feedback") public Map<String,Object> feedback(Authentication auth,@PathVariable String id,@RequestBody JsonNode input){return service.feedback(id,AuthController.required(auth),input);}
 @PostMapping("/activities/{id}/feedback/stop-sharing")
 public Map<String,Object> stopSharing(Authentication auth, @PathVariable String id, @RequestBody JsonNode input) {
     return service.stopSharing(id, AuthController.required(auth), input);
 }
}
