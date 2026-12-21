package com.activityassistant.service;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.mapper.ClassroomMapper;
import com.activityassistant.mapper.ClassroomSubmissionMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.WorkspaceAccess;
import com.activityassistant.support.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ClassActionsTest {
    private final WorkspaceAccess access = mock(WorkspaceAccess.class);
    private final ClassroomMapper data = mock(ClassroomMapper.class);
    private final ClassroomSubmissionMapper files = mock(ClassroomSubmissionMapper.class);
    private final ClassNotificationService notifications = mock(ClassNotificationService.class);
    private final AuditService audits = mock(AuditService.class);
    private final ClassroomService classroom = new ClassroomService(data, files, null, audits, null, notifications, null);
    private final ClassActionsService actions = new ClassActionsService(access, classroom, data, notifications, audits, null);
    private final AccountPrincipal delegate = new AccountPrincipal(
            "member", "member", "班长", "", "participant", "active", "", 0);
    private final AccountPrincipal manager = new AccountPrincipal(
            "teacher", "teacher", "老师", "", "manager", "active", "", 0);

    @Test
    void delegatedHomeworkUsesActualCreatorAndDoesNotSendAnUnrequestedChatMessage() {
        when(data.listClassAccounts("room")).thenReturn(List.of(Map.of("account_id", "student")));
        var body = new ApiModels.TodoCreateRequest("习题", "", "2099-01-01T18:00", "homework", null);
        var result = actions.publishAssignment(delegate, "org", "room", body);
        verify(access).requireClass(delegate, "org", "room", "school:assignment:publish");
        verify(data).insertTodo(eq(result.get("id").toString()), eq("room"), eq(delegate.id()), eq("习题"),
                eq(""), eq("homework"), eq("2099-01-01T18:00"), anyString());
        verify(data).assignTodo(eq(result.get("id")), eq("student"), anyString());
        verifyNoInteractions(notifications);
    }

    @Test
    void homeworkWithNoticeRequiresBothPermissionsBeforeInsertingAnything() {
        doThrow(ApiException.forbidden("无通知权限")).when(access)
                .requireClass(delegate, "org", "room", "school:notice:publish");
        var body = new ApiModels.TodoCreateRequest("练习", "", "2099-01-01T18:00", "homework", true);
        assertThatThrownBy(() -> actions.publishAssignment(delegate, "org", "room", body))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(access).requireClass(delegate, "org", "room", "school:assignment:publish");
        verifyNoInteractions(data, notifications, audits);
    }

    @Test
    void reviewRejectsAnotherClassOrNonHomeworkBeforeOpeningTheFile() {
        when(data.findTodo("other")).thenReturn(Optional.of(Map.of("class_id", "elsewhere", "kind", "homework")));
        when(data.findTodo("task")).thenReturn(Optional.of(Map.of("class_id", "room", "kind", "task")));
        for (String id : List.of("other", "task")) {
            assertThatThrownBy(() -> actions.submission(delegate, "org", "room", id, "student"))
                    .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.NOT_FOUND));
        }
        verify(access, times(2)).requireClass(delegate, "org", "room", "school:assignment:review");
        verifyNoInteractions(files);
    }

    @Test
    void remindersOnDelegatedHomeworkUseTheManagerWhoRequestedThem() {
        when(data.findClass("room")).thenReturn(Optional.of(Map.of("id", "room")));
        when(data.findMembership("room", manager.id())).thenReturn(Optional.of(Map.of("organization_id", "org", "role", "owner")));
        when(data.findTodoClass("task")).thenReturn(Optional.of(Map.of("class_id", "room")));
        when(data.findTodoChannel("task")).thenReturn(Optional.of(Map.of("class_id", "room", "creator_id", delegate.id(),
                "title", "习题", "deadline", "2099-01-01T18:00")));
        when(data.listMissingNames("task")).thenReturn(List.of(Map.of("display_name", "学生")));
        classroom.scheduleReminder(manager, "task", "2099-01-01T16:00");
        verify(data).insertReminder(anyString(), eq("task"), eq("2099-01-01T16:00"), anyString(), eq(manager.id()));
        classroom.remindMissing(manager, "task", false);
        verify(notifications).remind(eq("task"), eq("room"), anyString(), eq("manual"), anyString(), eq(manager.id()));
        classroom.remindMissing(null, "task", true, "key", manager.id());
        verify(notifications).remind(eq("task"), eq("room"), anyString(), eq("scheduled"), eq("key"), eq(manager.id()));
        assertThatThrownBy(() -> classroom.remindMissing(delegate, "task", false))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void scheduledReminderChecksManagerMembershipAgainBeforeSending() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        ClassChatService chat = mock(ClassChatService.class);
        DeliveryLogService logs = mock(DeliveryLogService.class);
        when(db.queryForObject(anyString(), eq(Boolean.class), eq("room"), eq(manager.id()))).thenReturn(false);
        var notifier = new ClassNotificationService(db, chat, logs, access);
        assertThatThrownBy(() -> notifier.remind("task", "room", "催交", "scheduled", "key", manager.id()))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(db).queryForObject(anyString(), eq(Boolean.class), eq("room"), eq(manager.id()));
        verifyNoInteractions(chat, logs);
    }
}
