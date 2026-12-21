package com.activityassistant.service;

import com.activityassistant.mapper.ActivityGateMapper;
import com.activityassistant.mapper.RegistrationMapper;
import com.activityassistant.support.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class RegistrationSnapshotTest {
    private final RegistrationMapper rows = mock(RegistrationMapper.class);
    private final ActivityGateMapper activities = mock(ActivityGateMapper.class);
    private final RegistrationService service = new RegistrationService(
            new ActivityGate(activities, new ObjectMapper(), null, mock(AuditService.class), null), rows);

    @Test void statsUseOneRosterForCountCapacityAndClosure() {
        when(rows.findActivityOwner("a")).thenReturn(Optional.of(Map.of("user_id", "owner")));
        when(rows.findActivityForm("a")).thenReturn(Optional.of(Map.of(
                "id", "f", "title", "报名", "fields_json", "[]", "activity_status", "ready",
                "registration_status", "open", "capacity", 1, "plan_json", "{\"description\":\"春游\"}")));
        when(rows.listRegistrations("f")).thenReturn(List.of(
                Map.of("status", "active"), Map.of("status", "cancelled")));

        var result = service.stats("a", "owner");
        assertThat(result.get("count")).isEqualTo(1L);
        assertThat((List<?>)result.get("registrations")).hasSize(2);
        var settings = (Map<?, ?>)result.get("settings");
        assertThat(settings.get("registration_count")).isEqualTo(result.get("count"));
        assertThat(settings.get("remaining")).isEqualTo(0L);
        assertThat(settings.get("closed_reason")).isEqualTo("名额已满");
        assertThat(settings.get("description")).isEqualTo("春游");
        verify(rows, never()).findPublicForm(anyString());
        verify(rows, never()).countActive(anyString());
    }

    @Test void cancelledActivityRejectsFreshRegistrationBeforeIdentityOrCapacityQueries() {
        when(rows.findFormActivity("f")).thenReturn(Optional.of(Map.of("activity_id", "a")));
        when(activities.lockActivity("a")).thenReturn(Optional.of(Map.of("status", "cancelled")));
        when(rows.lockForm("f")).thenReturn(Optional.of(Map.of(
                "activity_id", "a", "fields_json", "[]", "registration_status", "open")));
        assertThatThrownBy(() -> service.register("f", "甲", "123", Map.of(), null, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("活动已取消");
        var order = inOrder(activities, rows);
        order.verify(activities).lockActivity("a");
        order.verify(rows).lockForm("f");
        order.verify(rows).findReplay(eq("f"), anyString());
        verify(rows, never()).listIdentityCandidates(anyString(), anyString());
        verify(rows, never()).countActive(anyString());
        verify(rows, never()).insert(any());
    }
}
