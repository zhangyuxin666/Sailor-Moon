package com.activityassistant.service;

import com.activityassistant.mapper.BehaviorMapper;
import com.activityassistant.mapper.RegistrationMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 账号报名：复用公开报名校验与活动行锁，所有入口共享同一份名额。 */
@Service
public class ActivityEnrollmentService {
    private final BehaviorMapper visibility;
    private final RegistrationMapper rows;
    private final RegistrationService registration;
    private final ActivityGate gate;

    public ActivityEnrollmentService(BehaviorMapper visibility, RegistrationMapper rows, RegistrationService registration, ActivityGate gate) {
        this.visibility=visibility; this.rows=rows; this.registration=registration; this.gate=gate;
    }

    private Map<String,Object> visible(String id, AccountPrincipal actor) {
        if (!"participant".equals(actor.role())) throw ApiException.forbidden("仅参与者可以报名");
        var activity=visibility.discoveryActivity(actor.id(),id);
        if (activity==null) throw ApiException.notFound("活动不存在或当前不可查看");
        return activity;
    }

    public Map<String,Object> state(String id, AccountPrincipal actor) {
        var activity=visible(id,actor);
        var form=rows.findActivityForm(id).orElse(null);
        var mine=rows.findAccountRegistration(id,actor.id());
        boolean enrolled=mine!=null && "active".equals(mine.get("status"));
        boolean checked=rows.accountCheckIns(id,actor.id())>0;
        var result=new LinkedHashMap<String,Object>();
        result.put("status",mine==null?"not_registered":mine.get("status"));
        result.put("registration_id",mine==null?null:mine.get("id"));
        result.put("name",mine==null?actor.displayName():mine.get("name"));
        result.put("contact",mine==null?"":mine.get("contact"));
        result.put("checked_in",checked);
        result.put("can_participate",rows.accountParticipants(id,actor.id())>0);
        result.put("can_cancel",enrolled && !checked && "ready".equals(activity.get("status")));
        String reason=null;
        if (!"ready".equals(activity.get("status"))) reason="cancelled".equals(activity.get("status"))?"活动已取消":"活动已结束";
        if (form==null) {
            if (reason==null) reason="负责人尚未创建报名表";
            result.put("fields",java.util.List.of());
        } else {
            var metadata=registration.metadata(String.valueOf(form.get("id")));
            for (String field:java.util.List.of("capacity","remaining","registration_deadline","fields")) result.put(field,metadata.get(field));
            if (reason==null) reason=(String)metadata.get("closed_reason");
        }
        result.put("can_join",!enrolled && reason==null);
        result.put("closed_reason",reason);
        return result;
    }

    @Transactional
    public Map<String,Object> join(String id, AccountPrincipal actor, String requestId, String name, String contact, Map<String,Object> extra) {
        gate.lock(id); visible(id,actor);
        var mine=rows.findAccountRegistration(id,actor.id());
        if (mine!=null && "active".equals(mine.get("status"))) return state(id,actor);
        try { UUID.fromString(requestId); } catch (Exception e) { throw ApiException.badRequest("报名请求标识无效，请刷新后重试"); }
        var current=state(id,actor);
        if (!Boolean.TRUE.equals(current.get("can_join"))) throw ApiException.badRequest(String.valueOf(current.get("closed_reason")));
        var form=rows.lockActivityForm(id).orElseThrow(()->ApiException.badRequest("负责人尚未创建报名表"));
        String formId=String.valueOf(form.get("id"));
        String key="member_"+actor.id()+"_"+requestId;
        if (rows.findReplay(formId,key).isPresent()) throw new ApiException(HttpStatus.CONFLICT,"该次报名已取消，请重新发起报名");
        var created=registration.register(formId,name,contact,extra,key,UUID.randomUUID().toString()+UUID.randomUUID());
        long registrationId=((Number)created.get("registration_id")).longValue();
        if (rows.bindAccount(registrationId,actor.id())!=1) throw new IllegalStateException("报名账号绑定失败");
        rows.addRegisteredParticipant(registrationId,LocalDateTime.now().toString());
        gate.audit(id,actor.id(),"registration.account_join","registration",String.valueOf(registrationId),Map.of());
        return state(id,actor);
    }

    @Transactional
    public Map<String,Object> cancel(String id, long registrationId, AccountPrincipal actor) {
        gate.lock(id); var activity=visible(id,actor);
        var mine=rows.findOwnedAccountRegistration(registrationId,id,actor.id());
        if (mine==null) throw ApiException.notFound("报名记录不存在或不属于本人");
        if ("cancelled".equals(mine.get("status"))) return state(id,actor);
        if (rows.accountCheckIns(id,actor.id())>0) throw ApiException.badRequest("已签到，不能取消报名");
        if (!"ready".equals(activity.get("status"))) throw ApiException.badRequest("活动已结束或取消，不能自行取消报名");
        rows.lockForm(mine.get("form_id")).orElseThrow();
        rows.cancelRegistration(LocalDateTime.now().toString(),registrationId);
        rows.removeCancelledParticipant(registrationId);
        gate.audit(id,actor.id(),"registration.account_cancel","registration",String.valueOf(registrationId),Map.of());
        return state(id,actor);
    }
}
