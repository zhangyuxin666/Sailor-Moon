// 验证跨组织成员导入、班级及群聊权限边界。

package com.activityassistant.service;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.config.AppProperties;
import com.activityassistant.mapper.ClassroomMapper;
import com.activityassistant.mapper.ClassroomSubmissionMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class ClassroomSecurityTest {
    private final ClassroomMapper db = mock(ClassroomMapper.class);
    private final AuthService auth = mock(AuthService.class);
    private final AuditService audits = mock(AuditService.class);
    private final ClassNotificationService notifications = mock(ClassNotificationService.class);
    private final AppProperties properties = mock(AppProperties.class);
    private final ClassroomService service = new ClassroomService(
            db, mock(ClassroomSubmissionMapper.class), auth, audits, mock(StorageService.class), notifications, properties);
    private final AccountPrincipal manager = new AccountPrincipal(
            "manager-id", "manager", "Manager", "", "manager", "active", "2026-10-25", 0);
    private Map<String, Object> classroom;

    @BeforeEach
    void ownClass() {
        classroom = new LinkedHashMap<>();
        classroom.put("id", "class-id");
        classroom.put("name", "Class");
        classroom.put("manager_id", manager.id());
        when(db.findClass("class-id")).thenReturn(Optional.of(classroom));
        when(db.findMembership("class-id", manager.id()))
                .thenReturn(Optional.of(Map.of("organization_id", "org-id", "role", "owner")));
    }

    @Test
    void existingActiveParticipantCanOnlyBeReusedWithinItsOwnOrganization() {
        existing("student", "participant", "active");
        when(db.listOrganizations("participant-id"))
                .thenReturn(List.of(Map.of("organization_id", "org-id")));

        Map<String, Object> result = service.importRoster(manager, "class-id", List.of(member(" student ")));

        assertThat(result.get("count")).isEqualTo(1);
        assertThat(((List<?>) result.get("members")).get(0)).isEqualTo(Map.of(
                "id", "participant-id", "username", "student", "display_name", "Existing name", "student_no", "001"));
        verifyNoInteractions(auth);
        verify(db).addClassMember(eq("class-id"), eq("participant-id"), anyString());
        verify(db, never()).addParticipant(anyString(), anyString(), anyString());
    }

    @Test
    void importRejectsParticipantFromAnotherOrganizationWithoutWritingAnything() {
        existing("student", "participant", "active");
        when(db.listOrganizations("participant-id"))
                .thenReturn(List.of(Map.of("organization_id", "other-org")));

        assertImportForbidden(List.of(member("student")));
    }

    @Test
    void importRejectsExistingUnclaimedParticipant() {
        existing("student", "participant", "active");

        assertImportForbidden(List.of(member("student")));
    }

    @Test
    void importRejectsHistoricalParticipantLinkedToSeveralOrganizations() {
        existing("student", "participant", "active");
        when(db.listOrganizations("participant-id"))
                .thenReturn(List.of(Map.of("organization_id", "org-id"), Map.of("organization_id", "other-org")));

        assertImportForbidden(List.of(member("student")));
    }

    @Test
    void importRejectsDeletedParticipant() {
        existing("student", "participant", "deleted");

        assertImportForbidden(List.of(member("student")));
    }

    @Test
    void importCannotReuseManagerAccount() {
        existing("student", "manager", "active");

        assertImportForbidden(List.of(member("student")));
    }

    @Test
    void invalidLaterMemberPreventsCreatingEarlierNewAccount() {
        existing("z-other", "participant", "active");
        when(db.listOrganizations("participant-id"))
                .thenReturn(List.of(Map.of("organization_id", "other-org")));

        assertImportForbidden(List.of(member("a-new"), member("z-other")));
    }

    @Test
    void duplicateNormalizedUsernameRejectsTheWholeImport() {
        assertThatThrownBy(() -> service.importRoster(manager, "class-id",
                List.of(member("student"), member(" student "))))
                .isInstanceOf(ApiException.class);
        assertNoMapperWrites();
        verifyNoInteractions(auth, audits);
    }

    @Test
    void siteOnlyTodoDoesNotReadOrSendToTheBoundGroup() {
        when(db.listClassAccounts("class-id"))
                .thenReturn(List.of(Map.of("account_id", "student-id")));

        var result = service.createTodo(manager, "class-id",
                new ApiModels.TodoCreateRequest("Homework", "", "2026-11-13T12:00:00", "homework"), false);

        assertThat(result).containsEntry("assigned_count", 1);
        verify(db).assignTodo(eq(result.get("id")), eq("student-id"), anyString());
        verifyNoInteractions(notifications);
    }

    private void existing(String username, String role, String status) {
        when(db.lockAccount(username))
                .thenReturn(Optional.of(Map.of("id", "participant-id", "username", username,
                        "role", role, "status", status, "display_name", "Existing name", "student_no", "001")));
    }

    private ApiModels.RosterMember member(String username) {
        return new ApiModels.RosterMember(username, "Input name", "999", "initial-password");
    }

    private void assertImportForbidden(List<ApiModels.RosterMember> members) {
        assertThatThrownBy(() -> service.importRoster(manager, "class-id", members))
                .isInstanceOf(ApiException.class);
        assertNoMapperWrites();
        verifyNoInteractions(auth, audits);
    }
    private void assertNoMapperWrites() {
        assertThat(mockingDetails(db).getInvocations()).noneMatch(invocation ->
                invocation.getMethod().isAnnotationPresent(org.apache.ibatis.annotations.Insert.class)
                || invocation.getMethod().isAnnotationPresent(org.apache.ibatis.annotations.Update.class));
    }
}
