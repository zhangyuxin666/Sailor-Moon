package com.activityassistant.service;

import com.activityassistant.entity.NewRegistration;
import com.activityassistant.mapper.RegistrationMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;

@Service
public class RegistrationService {
    private final ActivityGate gate;
    private final RegistrationMapper registrations;

    public RegistrationService(ActivityGate gate, RegistrationMapper registrations) {
        this.gate = gate;
        this.registrations = registrations;
    }
<<<<<<< Updated upstream
    private Map<String,Object> form(String id) {
=======
    // 先锁活动再锁表单，与修改报名规则的操作使用同一加锁顺序。
    private record LockedForm(Map<String,Object> activity, Map<String,Object> form) {}

    private LockedForm lockForm(String id) {
>>>>>>> Stashed changes
        Map<String,Object> ref=registrations.findFormActivity(id).orElseThrow(()->ApiException.notFound("报名表不存在"));
        var activity=gate.lock(String.valueOf(ref.get("activity_id")));
        return new LockedForm(activity, registrations.lockForm(id).orElseThrow());
    }
    private long count(String id){return registrations.countActive(id);}
    public static Map<String,Object> validate(JsonNode fields,String name,String contact,Map<String,Object> extra) {
        if(name==null || name.isBlank() || name.length()>120)throw ApiException.badRequest("姓名必须为1至120字");
        if(contact==null || contact.isBlank() || contact.length()>255)throw ApiException.badRequest("联系方式必须为1至255字");
        Map<String,JsonNode> schema=new LinkedHashMap<>();
        for(JsonNode field:fields)if(!Set.of("name","contact").contains(field.path("name").asText()))schema.put(field.path("name").asText(),field);
        Map<String,Object> result=new LinkedHashMap<>();
        if(extra!=null) for(var item:extra.entrySet()) {
            if(!schema.containsKey(item.getKey()))throw ApiException.badRequest("不支持的回答字段："+item.getKey());
            if(!(item.getValue() instanceof String text) || text.length()>2000)throw ApiException.badRequest("回答须为最多2000字的文本："+schema.get(item.getKey()).path("label").asText());
            result.put(item.getKey(),text.strip());
        }
        for(var field:schema.entrySet()) {
            String value=String.valueOf(result.getOrDefault(field.getKey(),"")),label=field.getValue().path("label").asText();
            if(field.getValue().path("required").asBoolean() && value.isBlank())throw ApiException.badRequest("请填写："+label);
            if(!value.isBlank() && "select".equals(field.getValue().path("type").asText())) {
                boolean found=false;for(JsonNode option:field.getValue().path("options"))found|=option.asText().equals(value);
                if(!found)throw ApiException.badRequest("请选择有效选项："+label);
            }
        }
        return result;
    }
    @Transactional
    public Map<String,Object> register(String formId,String name,String contact,Map<String,Object> extra,String requestId,String cancelToken) {
        // 已提交的回执只读返回，避免重试与名额变更争抢同一把活动锁。
        // 查询落空并不代表首次提交，等待锁期间其他请求仍可能成功。
        boolean clientReceipt=requestId!=null;
        if(clientReceipt) gate.requestId(requestId);
        var receipt=clientReceipt ? registrations.committedReceipt(formId,requestId).orElse(null) : null;
        var locked=receipt==null ? lockForm(formId) : null;
        var f=receipt==null ? locked.form() : receipt;
        String activityId=String.valueOf(f.get("activity_id"));
        Map<String,Object> answers=validate(gate.parse(f.get("fields_json")),name,contact,extra);
        name=name.strip();contact=contact.strip();
        if(!clientReceipt) requestId=UUID.randomUUID().toString();
        if(cancelToken==null && !clientReceipt)cancelToken=UUID.randomUUID().toString()+UUID.randomUUID();
        if(cancelToken==null || !cancelToken.matches("[A-Za-z0-9-]{32,100}"))throw ApiException.badRequest("报名回执标识无效");
        String tokenHash=ActivityGate.hash(cancelToken);
<<<<<<< Updated upstream
        Map<String,Object> old=registrations.findReplay(formId,requestId).orElse(null);
=======
        // 先按请求标识查回执。报名关闭或名额已满后，相同请求仍可取回原记录。
        Map<String,Object> old=receipt!=null ? receipt : registrations.findReplay(formId,requestId).orElse(null);
>>>>>>> Stashed changes
        if(old!=null) {
            if(!name.equals(old.get("name")) || !contact.equals(old.get("contact")) || !gate.parse(old.get("extra_json")).equals(gate.tree(answers)) || !tokenHash.equals(old.get("cancel_token_hash")))
                throw new ApiException(HttpStatus.CONFLICT,"报名请求标识已经用于其他内容");
            return Map.of("registration_id",old.get("id"),"form_id",formId,"status",old.get("status"),"cancellation_token",cancelToken,"idempotent",true);
        }
        gate.active(locked.activity());
        if(!"open".equals(f.get("registration_status")))throw ApiException.badRequest("报名已关闭");
        if(f.get("registration_deadline")!=null && !gate.time(String.valueOf(f.get("registration_deadline"))).isAfter(Instant.now()))throw ApiException.badRequest("报名已截止");
        String identity=ActivityGate.identity(name,contact);
<<<<<<< Updated upstream
        boolean historicalDuplicate=registrations.listLegacyIdentities(formId).stream()
                .anyMatch(r->identity.equals(ActivityGate.identity(String.valueOf(r.get("name")),String.valueOf(r.get("contact")))));
        if(historicalDuplicate || registrations.findActiveIdentity(formId,identity).isPresent())throw new ApiException(HttpStatus.CONFLICT,"该姓名和联系方式已报名，请勿重复提交");
=======
        // 旧记录可能缺少身份散列，因此还要用原始姓名和联系方式检测重复报名。
        boolean duplicate=registrations.listIdentityCandidates(formId,identity).stream()
                .anyMatch(r->r.get("identity_key")!=null ||
                        identity.equals(ActivityGate.identity(String.valueOf(r.get("name")),String.valueOf(r.get("contact")))));
        if(duplicate)throw new ApiException(HttpStatus.CONFLICT,"该姓名和联系方式已报名，请勿重复提交");
>>>>>>> Stashed changes
        if(f.get("capacity")!=null && count(formId)>=((Number)f.get("capacity")).longValue())throw new ApiException(HttpStatus.CONFLICT,"报名名额已满");
        long id = registrations.insert(new NewRegistration(formId, name, contact,
                gate.json(answers), LocalDateTime.now().toString(), identity, requestId, tokenHash));
        gate.audit(activityId,null,"registration.create","registration",String.valueOf(id),Map.of("form_id",formId));
        return Map.of("registration_id",id,"form_id",formId,"status","active","cancellation_token",cancelToken);
    }
    @Transactional
    public Map<String,Object> cancel(String formId,long id,String token) {
        Map<String,Object> f=lockForm(formId).form();
        Map<String,Object> row=registrations.lockRegistration(id,formId).orElseThrow(()->ApiException.notFound("报名记录不存在"));
        if(token==null || row.get("cancel_token_hash")==null || !MessageDigest.isEqual(ActivityGate.hash(token).getBytes(java.nio.charset.StandardCharsets.UTF_8),String.valueOf(row.get("cancel_token_hash")).getBytes(java.nio.charset.StandardCharsets.UTF_8)))
            throw ApiException.forbidden("报名回执无效，不能取消他人报名");
        boolean old="cancelled".equals(row.get("status"));
        if(!old){
            registrations.cancelRegistration(LocalDateTime.now().toString(),id);
            gate.audit(String.valueOf(f.get("activity_id")),null,"registration.cancel","registration",String.valueOf(id),Map.of("form_id",formId));
        }
        return Map.of("registration_id",id,"status","cancelled","idempotent",old);
    }
    public Map<String,Object> receipt(String formId,long id,String token) {
        Map<String,Object> row=registrations.findReceipt(id,formId).orElseThrow(()->ApiException.notFound("报名记录不存在"));
        if(token==null || token.length()<32 || token.length()>100 || row.get("cancel_token_hash")==null || !MessageDigest.isEqual(ActivityGate.hash(token).getBytes(java.nio.charset.StandardCharsets.UTF_8),String.valueOf(row.get("cancel_token_hash")).getBytes(java.nio.charset.StandardCharsets.UTF_8)))throw ApiException.forbidden("报名回执无效");
        return Map.of("registration_id",row.get("id"),"status",row.get("status"));
    }
    @Transactional
    public Map<String,Object> cancelByOwner(String activityId,long id,AccountPrincipal actor,JsonNode input) {
        gate.owner(activityId,actor);String request=input.path("request_id").asText();
        Map<String,Object> payload=Map.of("registration_id",id,"input",input);
        var replay=gate.replay(activityId,request,"registration_cancel",payload);if(replay!=null)return replay;
        var row=registrations.findOwnerRegistration(id,activityId).orElseThrow(()->ApiException.notFound("报名记录不存在"));
        registrations.lockForm(row.get("form_id")).orElseThrow();
        String reason=input.path("reason").asText("").strip();if(reason.isBlank() || reason.length()>1000)throw ApiException.badRequest("请填写取消原因");
        if("cancelled".equals(row.get("status")))return Map.of("registration_id",id,"status","cancelled","idempotent",true);
        registrations.cancelRegistration(LocalDateTime.now().toString(),id);
        return gate.change(activityId,actor,request,"registration_cancel",payload,Map.of("registration_id",id,"status","cancelled"),"报名取消："+row.get("name")+"；原因："+reason,List.of());
    }
    @Transactional
    public Map<String,Object> settings(String activityId,AccountPrincipal actor,JsonNode input) {
        var activity=gate.owner(activityId,actor);
        String request=input.path("request_id").asText();var replay=gate.replay(activityId,request,"registration_settings",input);if(replay!=null)return replay;
        gate.active(activity);
        Map<String,Object> f=registrations.lockActivityForm(activityId).orElseThrow(()->ApiException.notFound("活动尚无报名表"));
        gate.version(f,input.path("expected_version"));
        if(input.hasNonNull("capacity") && (!input.path("capacity").isIntegralNumber() || !input.path("capacity").canConvertToInt()))throw ApiException.badRequest("报名容量必须为整数或留空");
        Integer capacity=input.path("capacity").isNull() || input.path("capacity").isMissingNode()?null:input.path("capacity").asInt(-1);
        if(capacity!=null && (capacity<1 || capacity>100000 || capacity<count(String.valueOf(f.get("id")))))throw ApiException.badRequest("容量须为1至100000且不少于当前有效报名人数");
        String deadline=input.path("registration_deadline").asText("");if(!deadline.isBlank())deadline=gate.time(deadline).toString();else deadline=null;
        String status=input.path("registration_status").asText();if(!Set.of("open","closed").contains(status))throw ApiException.badRequest("报名状态无效");
        registrations.updateSettings(capacity,deadline,status,f.get("id"));
        return gate.change(activityId,actor,request,"registration_settings",input,Map.of("form_id",f.get("id"),"version",((Number)f.get("version")).intValue()+1),"报名规则已更新",List.of());
    }
    public Map<String,Object> metadata(String id) {
        var form=registrations.findPublicForm(id).orElseThrow(()->ApiException.notFound("报名表不存在"));
        return metadata(form,((Number)form.get("registration_count")).longValue());
    }

    private Map<String,Object> metadata(Map<String,Object> form,long active) {
        Map<String,Object> f=new LinkedHashMap<>(form);
        JsonNode plan=gate.parse(f.remove("plan_json"));f.put("fields",gate.parse(f.remove("fields_json")));f.put("description",plan.path("description").asText(""));f.put("event_time",plan.path("event_time").asText(null));
        f.put("registration_count",active);f.put("remaining",f.get("capacity")==null?null:Math.max(0,((Number)f.get("capacity")).longValue()-active));
        String reason="cancelled".equals(f.get("activity_status"))?"活动已取消":!"open".equals(f.get("registration_status"))?"报名已关闭":f.get("registration_deadline")!=null && !gate.time(String.valueOf(f.get("registration_deadline"))).isAfter(Instant.now())?"报名已截止":f.get("capacity")!=null && active>=((Number)f.get("capacity")).longValue()?"名额已满":null;
        f.put("accepting_registrations",reason==null);f.put("closed_reason",reason);return f;
    }
    // 同一快照读取设置和明细，避免并发报名或取消时统计数字与名单不符。
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> stats(String activityId,String username) {
        Map<String,Object> owner=registrations.findActivityOwner(activityId).orElseThrow(()->ApiException.notFound("活动不存在"));
        if(!username.equals(owner.get("user_id")))throw ApiException.forbidden("只能查看自己活动的报名统计");
        Map<String,Object> f=registrations.findActivityForm(activityId).orElseThrow(()->ApiException.notFound("活动尚无报名表"));
        var records=registrations.listRegistrations(f.get("id"));
        var rows=new ArrayList<Map<String,Object>>(records.size());
        long active=0;
        for(var record:records) {
            var row=new LinkedHashMap<>(record);
            row.put("extra",gate.parse(row.remove("extra_json")));
            if("active".equals(row.get("status"))) active++;
            rows.add(row);
        }
        var settings=metadata(f,active);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("form_id",f.get("id"));
        result.put("title",f.get("title"));
        result.put("fields",settings.get("fields"));
        result.put("count",active);
        result.put("registrations",rows);
        result.put("settings",settings);
        return result;
    }
}
