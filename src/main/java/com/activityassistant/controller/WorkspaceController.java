package com.activityassistant.controller;

import com.activityassistant.security.*;
import com.activityassistant.service.ContactService;
import com.activityassistant.service.AnalyticsService;
import com.activityassistant.service.WorkspaceService;
import com.activityassistant.service.WorkspaceService.*;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import java.util.*;

/** 工作台 HTTP 入口。Spring Security 从当前请求注入 actor，路径参数 org 只是目标组织，服务层还要验权。 */
@RestController
@RequestMapping("/auth/workspace")
public class WorkspaceController {
    private final WorkspaceService service;
    private final ContactService contacts;
    private final AnalyticsService analytics;

    // 工作台负责角色和字典，个人联系方式单独交给 ContactService，避免把电话数据混入成员列表。
    public WorkspaceController(WorkspaceService service, ContactService contacts, AnalyticsService analytics) {
        this.service = service;
        this.contacts = contacts;
        this.analytics = analytics;
    }

    // 返回基础角色、侧栏及各组织的授权快照，供 Layout 和 Workspace 两级导航使用。
    @GetMapping
    public Map<String,Object> menu(@AuthenticationPrincipal AccountPrincipal actor) {
        return service.navigation(actor);
    }

    // 一次加载角色、可授予菜单、班级和成员，供角色编辑器及成员授权页复用。
    @GetMapping("/{org}/roles")
    public Map<String,Object> roles(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org) {
        return service.roles(actor,org);
    }

    // 请求体先做字段校验，进入方法后由审计切面包围业务调用。新增或编辑取决于角色 ID。
    @PostMapping("/{org}/roles")
    @Audited("workspace.role.save")
    public void saveRole(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                         @Valid @RequestBody Role body) {
        service.saveRole(actor,org,body);
    }

    // 删除必须同时指定组织与角色。服务层先撤销关联会话，再删除角色。
    @DeleteMapping("/{org}/roles/{role}")
    @Audited("workspace.role.delete")
    public void deleteRole(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                           @PathVariable String role) {
        service.deleteRole(actor,org,role);
    }

    // actor 是执行授权的管理员，body.account 是目标成员。传空角色集合可撤销附加权限。
    @PostMapping("/{org}/grant")
    @Audited("workspace.role.assign")
    public void assign(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                       @Valid @RequestBody Grant body) {
        service.assign(actor,org,body);
    }

    // 班级概览只返回授权班级的名称和人数，不暴露完整花名册。
    @GetMapping("/{org}/classes")
    public List<Map<String,Object>> classes(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org) {
        return service.classes(actor,org);
    }

    // 活动查询由服务层计算数据范围，浏览器无法自行指定可见班级集合。
    @GetMapping("/{org}/activity-classes")
    public List<Map<String,Object>> activityClasses(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org) {
        return service.activityClasses(actor,org);
    }

    @GetMapping("/{org}/action-classes")
    public List<Map<String,Object>> actionClasses(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                                  @RequestParam String permission) {
        return service.actionClasses(actor,org,permission);
    }

    @GetMapping("/{org}/classes/{classId}/analytics")
    public Map<String,Object> classOverview(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                             @PathVariable String classId, @RequestParam(defaultValue="30") int days) {
        return analytics.classOverview(actor,org,classId,days);
    }

    @GetMapping("/{org}/activities")
    public List<Map<String,Object>> activities(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                                                @RequestParam(required=false) String classId) {
        return service.activities(actor,org,classId);
    }

    // 返回字典项及行版本，编辑或删除必须带回读取时的版本。
    @GetMapping("/{org}/dictionary")
    public List<Map<String,Object>> dictionary(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org) {
        return service.dictionary(actor,org);
    }

    // POST 仅新增，已有状态码不会被覆盖。新增与编辑使用不同的权限码。
    @PostMapping("/{org}/dictionary")
    @Audited("workspace.dictionary.save")
    public void saveEntry(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                          @Valid @RequestBody Entry body) {
        service.addEntry(actor,org,body);
    }

    // PUT 修改名称或启用状态。版本冲突由异常处理器返回 409。
    @PutMapping("/{org}/dictionary")
    @Audited("workspace.dictionary.edit")
    public void editEntry(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                          @Valid @RequestBody Entry body) {
        service.editEntry(actor,org,body);
    }

    // 删除时状态码来自路径，版本来自查询参数，缺少版本也无法匹配记录。
    @DeleteMapping("/{org}/dictionary/{code}")
    @Audited("workspace.dictionary.delete")
    public void deleteEntry(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable String org,
                            @PathVariable String code, @RequestParam(required=false) UUID version) {
        service.deleteEntry(actor,org,code,version);
    }

    // 联系电话请求只携带密文和非负版本。账号从当前身份取，不能在请求体中指定他人。
    public record Contact(String encrypted, @jakarta.validation.constraints.NotNull @jakarta.validation.constraints.PositiveOrZero Long version) {}

    // 返回脱敏号码、RSA 公钥、版本和 OAEP 标签。私钥始终保留在服务端。
    @GetMapping("/contact")
    public Map<String,Object> contact(@AuthenticationPrincipal AccountPrincipal actor) throws java.security.GeneralSecurityException {
        return contacts.read(actor);
    }

    // 外层审计记录保存结果，内层调用穿过 ContactService 的解密切面，明文不进入审计参数。
    @PostMapping("/contact")
    @Audited("workspace.contact.save")
    public void contact(@AuthenticationPrincipal AccountPrincipal actor, @Valid @RequestBody Contact body) {
        contacts.save(actor,body.version(),body.encrypted());
    }
}
