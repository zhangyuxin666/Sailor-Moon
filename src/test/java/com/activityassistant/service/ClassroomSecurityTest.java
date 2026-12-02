// 验证跨组织成员导入、班级及 QQ 权限边界。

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
    private final QqService qq = mock(QqService.class);
    private final AppProperties properties = mock(AppProperties.class);
    private final ClassroomService service = new ClassroomService(
            db, mock(ClassroomSubmissionMapper.class), auth, audits, mock(StorageService.class), qq, properties);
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
    void firstClassFormOffersBindingCodeBeforeAnyClassExists() {
        when(properties.qqConfigured()).thenReturn(true);
        when(db.lockAccount(manager.username())).thenReturn(Optional.of(Map.of("id", manager.id())));
        when(qq.managerBindingCode(manager.username())).thenReturn("123456");

        assertThat(service.newClassQqBindings(manager))
                .containsEntry("qq_configured", true).containsEntry("binding_code", "123456");

        var order = inOrder(db, qq);
        order.verify(db).insertOrganization(anyString(), anyString(), eq(manager.id()), anyString());
        order.verify(db).addOrganizationOwner(anyString(), eq(manager.id()), anyString());
        order.verify(qq).managerBindingCode(manager.username());
        verify(db, never()).insertClass(anyString(), anyString(), anyString(), any(), anyString());
    }

    @Test
    void firstClassFormReportsWhenTheQqBotIsUnconfigured() {
        assertThat(service.newClassQqBindings(manager))
                .containsEntry("qq_configured", false).containsEntry("binding_code", null);

        verifyNoInteractions(db);
        verify(qq, never()).managerBindingCode(anyString());
    }

    @Test
    void newClassDoesNotInheritAnyQqGroup() {
        when(auth.organizationOf(manager.id())).thenReturn("org-id");

        Map<String, Object> result = service.createClass(manager, "New class", null);

        assertThat(result).containsEntry("qq_group_bound", false);
        verifyNoInteractions(qq);
    }

    @Test
    void newClassesSaveTheirOwnAuthorizedQqGroup() {
        when(auth.organizationOf(manager.id())).thenReturn("org-id");
        when(qq.isGroupAuthorized("org-id", "group-a")).thenReturn(true);
        when(qq.isGroupAuthorized("org-id", "group-b")).thenReturn(true);

        var first = service.createClass(manager, "Class A", "group-a");
        var second = service.createClass(manager, "Class B", "group-b");

        assertThat(first).containsEntry("qq_group_bound", true);
        assertThat(second).containsEntry("qq_group_bound", true);
        verify(db).insertClass(eq(first.get("id").toString()), eq("Class A"), eq(manager.id()), eq("group-a"), anyString());
        verify(db).insertClass(eq(second.get("id").toString()), eq("Class B"), eq(manager.id()), eq("group-b"), anyString());
    }

    @Test
    void rejectsUnauthorizedQqGroupBeforeCreatingTheClass() {
        when(auth.organizationOf(manager.id())).thenReturn("org-id");

        assertThatThrownBy(() -> service.createClass(manager, "Class A", "foreign-group"))
                .isInstanceOf(ApiException.class).hasMessageContaining("本组织");
        verifyNoInteractions(db);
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
    void bindingListMasksHistoricalUnauthorizedGroup() {
        classroom.put("qq_group_openid", "foreign-group");
        when(qq.authorizedGroups("org-id")).thenReturn(List.of(Map.of(
                "group_openid", "own-group", "group_label", "Own group")));

        Map<String, Object> result = service.classQqBindings(manager, "class-id");

        assertThat(result).containsEntry("group_openid", null)
                .containsEntry("qq_group_bound", false).containsEntry("binding_needs_update", true);
        assertThat((List<?>) result.get("groups")).hasSize(1);
        assertNoMapperWrites();
    }

    @Test
    void classCanBeExplicitlyBoundAfterTheGroupWasConnected() {
        when(qq.isGroupAuthorized("org-id", "own-group")).thenReturn(true);

        Map<String, Object> result = service.bindClassGroup(manager, "class-id", " own-group ");

        assertThat(result).containsEntry("group_openid", "own-group").containsEntry("qq_group_bound", true);
        verify(db).updateGroup("own-group", "class-id");
        verify(audits).write(eq("class.qq_binding_update"), eq(manager.id()), eq("org-id"),
                eq("class"), eq("class-id"), any());
    }

    @Test
    void unauthorizedGroupCannotBeWrittenToAClass() {
        assertThatThrownBy(() -> service.bindClassGroup(manager, "class-id", "foreign-group"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("本组织");
        assertNoMapperWrites();
        verifyNoInteractions(audits);
    }

    @Test
    void classCanBeUnboundWithoutSendingAnyMessage() {
        classroom.put("qq_group_openid", "old-group");

        Map<String, Object> result = service.bindClassGroup(manager, "class-id", null);

        assertThat(result).containsEntry("group_openid", null).containsEntry("qq_group_bound", false);
        verify(db).updateGroup(null, "class-id");
        verifyNoInteractions(qq);
    }

    @Test
    void managerCannotReadOrUpdateOtherOrganizationsClassBindings() {
        when(db.findMembership("class-id", manager.id())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.classQqBindings(manager, "class-id")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.bindClassGroup(manager, "class-id", "group")).isInstanceOf(ApiException.class);
        assertNoMapperWrites();
        verifyNoInteractions(qq, audits);
    }

    @Test
    void historicalForeignGroupStopsTodoPublicationBeforeAnyInsert() {
        classroom.put("qq_group_openid", "foreign-group");

        assertThatThrownBy(() -> service.createTodo(manager, "class-id",
                new ApiModels.TodoCreateRequest("Homework", "", "2026-10-26T12:00:00", "homework")))
                .isInstanceOf(ApiException.class).hasMessageContaining("重新选择");
        assertNoMapperWrites();
        verify(qq, never()).sendGroup(anyString(), anyString(), anyString());
    }

    @Test
    void siteOnlyTodoDoesNotReadOrSendToTheBoundGroup() {
        classroom.put("qq_group_openid", "bound-group");
        when(db.listClassAccounts("class-id"))
                .thenReturn(List.of(Map.of("account_id", "student-id")));

        var result = service.createTodo(manager, "class-id",
                new ApiModels.TodoCreateRequest("Homework", "", "2026-11-13T12:00:00", "homework"), false);

        assertThat(result).containsEntry("assigned_count", 1);
        verify(db).assignTodo(eq(result.get("id")), eq("student-id"), anyString());
        verifyNoInteractions(qq);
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
