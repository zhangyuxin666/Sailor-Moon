package com.activityassistant.service;
import com.activityassistant.mapper.ActivityGateMapper;
import com.activityassistant.mapper.RegistrationMapper;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.aopalliance.intercept.MethodInterceptor;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class RegistrationReplayTest {
    private final ActivityGateMapper gateMapper = mock(ActivityGateMapper.class);
 private final RegistrationMapper mapper = mock(RegistrationMapper.class);
 private final String token="known-client-cancellation-token-12345678";
 private RegistrationService service;
 private final Map<String,Object> registration=new LinkedHashMap<>();
 @BeforeEach void setup(){
  ActivityGate target=new ActivityGate(gateMapper,new ObjectMapper(),null,mock(AuditService.class),mock(BackgroundJobService.class));
  ProxyFactory factory=new ProxyFactory(target);factory.setProxyTargetClass(true);factory.addAdvice((MethodInterceptor)invocation->invocation.proceed());
  ActivityGate proxy=(ActivityGate)factory.getProxy();service=new RegistrationService(proxy,mapper);
  when(mapper.findFormActivity("form")).thenReturn(Optional.of(Map.of("activity_id","activity")));
  when(gateMapper.lockActivity("activity")).thenReturn(Optional.of(Map.of("status","cancelled")));
  when(mapper.lockForm("form")).thenReturn(Optional.of(Map.of("activity_id","activity","registration_status","closed","fields_json","[{\"name\":\"choice\",\"label\":\"选择\",\"type\":\"select\",\"options\":[\"A\",\"B\"],\"required\":true}]")));
  registration.putAll(Map.of("id",1L,"name","Name","contact","contact","extra_json","{\"choice\":\"A\"}","status","active","cancel_token_hash",ActivityGate.hash(token)));
  when(mapper.findReplay("form","request_123")).thenReturn(Optional.of(registration));
 }
 @Test void proxiedGateSupportsReplayAfterFormClosesWithoutCreatingAnything(){
  var response=service.register("form","Name","contact",Map.of("choice","A"),"request_123",token);
  assertThat(response).containsEntry("idempotent",true).containsEntry("registration_id",1L).containsEntry("cancellation_token",token);
  verify(mapper, never()).insert(any());verify(mapper, never()).cancelRegistration(anyString(), anyLong());
  var ordered=inOrder(mapper,gateMapper);
  ordered.verify(mapper).committedReceipt("form","request_123");
  ordered.verify(gateMapper).lockActivity("activity");
  ordered.verify(mapper).lockForm("form");
  ordered.verify(mapper).findReplay("form","request_123");
 }
 @Test void committedReceiptChecksTokenAndAnswersWithoutTakingWriteLocks(){
  registration.put("fields_json","[{\"name\":\"choice\",\"label\":\"选择\"}]");
  registration.put("activity_id","activity");
  registration.put("status","cancelled");
  when(mapper.committedReceipt("form","request_123")).thenReturn(Optional.of(registration));
  assertThat(service.register("form","Name","contact",Map.of("choice","A"),"request_123",token))
          .containsEntry("status","cancelled").containsEntry("idempotent",true);
  assertThatThrownBy(()->service.register("form","Name","contact",Map.of("choice","B"),"request_123",token))
          .isInstanceOf(ApiException.class).hasMessageContaining("其他内容");
  assertThatThrownBy(()->service.register("form","Name","contact",Map.of("choice","A"),"request_123",token+"0"))
          .isInstanceOf(ApiException.class).hasMessageContaining("其他内容");
  verify(gateMapper,never()).lockActivity(anyString());
  verify(mapper,never()).lockForm(any());
  verify(mapper,never()).insert(any());
 }
 @Test void sameRequestCannotBeUsedForDifferentAnswersOrReceipt(){
  assertThatThrownBy(()->service.register("form","Name","contact",Map.of("choice","B"),"request_123",token)).isInstanceOf(ApiException.class).hasMessageContaining("其他内容");
  assertThatThrownBy(()->service.register("form","Name","contact",Map.of("choice","A"),"request_123","different-client-cancellation-token-12345678")).isInstanceOf(ApiException.class);
  verify(mapper, never()).insert(any());
 }
 @Test void cancelledReceiptReplayDoesNotReactivateTheRegistration(){
  registration.put("status","cancelled");var result=service.register("form","Name","contact",Map.of("choice","A"),"request_123",token);
  assertThat(result).containsEntry("status","cancelled").containsEntry("idempotent",true);verify(mapper, never()).cancelRegistration(anyString(), anyLong());
 }
}
