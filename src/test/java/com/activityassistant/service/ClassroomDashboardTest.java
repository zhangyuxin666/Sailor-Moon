package com.activityassistant.service;

import com.activityassistant.mapper.ClassroomMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.Ids;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ClassroomDashboardTest {
    private final AccountPrincipal manager = new AccountPrincipal(
            Ids.accountId(), "teacher", "老师", "", "manager", "active", "now", 0);

    private ClassroomService service(ClassroomMapper db) {
        return new ClassroomService(db, null, null, null, null, null, null);
    }

    @Test void dashboardUsesTwoMapperCallsRegardlessOfClassAndTodoCounts() {
        var db = mock(ClassroomMapper.class);
        var classes = List.of(Map.<String,Object>of("id", "a"), Map.<String,Object>of("id", "b"));
        var todos = List.of(Map.<String,Object>of("id", "1"), Map.<String,Object>of("id", "2"));
        when(db.listManagedClasses(manager.id())).thenReturn(classes);
        when(db.listManagedTodos(manager.id())).thenReturn(todos);

        assertThat(service(db).dashboard(manager))
                .containsEntry("classes", classes).containsEntry("todos", todos);
        verify(db).listManagedClasses(manager.id());
        verify(db).listManagedTodos(manager.id());
        verifyNoMoreInteractions(db);
    }

    @Test void participantKeepsFallbackForMalformedPlansAndNeverReceivesPlanJson() {
        var db = mock(ClassroomMapper.class);
        var actor = new AccountPrincipal(Ids.accountId(), "student", "学生", "", "participant", "active", "now", 0);
        when(db.listAssignedTasks(actor.id())).thenReturn(List.of(
                Map.of("created_at", "a", "plan_json", "{\"event_time\":\"b\"}"),
                Map.of("created_at", "c", "plan_json", "{")));
        assertThat(service(db).dashboard(actor)).containsEntry("activity_tasks", List.of(
                Map.of("created_at", "a", "event_time", "b"),
                Map.of("created_at", "c", "event_time", "c")));
        verify(db, never()).listManagedTodos(anyString());
    }

    @Test
    @EnabledIfSystemProperty(named = "workspace.test.jdbc", matches = ".+")
    @SuppressWarnings("unchecked")
    void postgresAggregatesOnlyManagedClassesAndPreservesClassThenTodoOrder() throws Exception {
        var source = new DriverManagerDataSource(System.getProperty("workspace.test.jdbc"),
                System.getProperty("workspace.test.user", "activity"), System.getProperty("workspace.test.password", "activity"));
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), source));
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        config.addMapper(ClassroomMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession(false)) {
            var db = session.getMapper(ClassroomMapper.class);
            var service = service(db);
            String teacher = manager.id(), other = Ids.accountId();
            String owned = Ids.shortId(), managed = Ids.shortId(), restricted = Ids.shortId();
            String recent = Ids.shortId(), older = Ids.shortId(), empty = Ids.shortId(), hidden = Ids.shortId();
            String first = Ids.shortId(), second = Ids.shortId(), third = Ids.shortId();
            try {
                assertThat(service.dashboard(manager)).containsEntry("classes", List.of()).containsEntry("todos", List.of());
                db.insertOrganization(owned, "甲", teacher, "now");
                db.addOrganizationOwner(owned, teacher, "now");
                db.insertOrganization(managed, "乙", other, "now");
                try (var insert = session.getConnection().prepareStatement(
                        "INSERT INTO organization_members(organization_id, account_id, role, created_at) VALUES (?, ?, 'manager', 'now')")) {
                    insert.setString(1, managed);
                    insert.setString(2, teacher);
                    insert.executeUpdate();
                }
                db.insertOrganization(restricted, "丙", other, "now");
                db.addOrganizationOwner(restricted, other, "now");
                db.addParticipant(restricted, teacher, "now");
                db.insertClass(recent, "新班", other, "2026-03-01");
                db.linkOrganization(recent, managed);
                db.insertClass(older, "旧班", teacher, "2026-01-01");
                db.linkOrganization(older, owned);
                db.insertClass(empty, "空班", teacher, "2026-02-01");
                db.linkOrganization(empty, owned);
                // 班级创建者在该组织已降为参与者，不应看到该组织的班级和待办。
                db.insertClass(hidden, "隐藏班", teacher, "2026-04-01");
                db.linkOrganization(hidden, restricted);
                String a = Ids.accountId(), b = Ids.accountId();
                db.addClassMember(recent, a, "now");
                db.addClassMember(recent, b, "now");
                db.insertTodo(first, recent, teacher, "A", "", "homework", "later", "2026-03-03");
                db.insertTodo(second, recent, teacher, "B", "", "homework", "later", "2026-03-02");
                db.insertTodo(third, older, teacher, "C", "", "homework", "later", "2026-03-04");
                db.insertTodo(Ids.shortId(), hidden, teacher, "D", "", "homework", "later", "2026-03-05");
                db.assignTodo(first, a, "now");
                db.assignTodo(first, b, "now");
                db.submitNote("完成", "now", "now", first, a);

                var result = service.dashboard(manager);
                var classes = (List<Map<String,Object>>) result.get("classes");
                var todos = (List<Map<String,Object>>) result.get("todos");
                assertThat(classes).extracting(row -> row.get("id")).containsExactly(recent, empty, older);
                assertThat(classes).extracting(row -> row.get("member_count")).containsExactly(2L, 0L, 0L);
                assertThat(todos).extracting(row -> row.get("id")).containsExactly(first, second, third);
                assertThat(todos.getFirst()).containsEntry("class_name", "新班")
                        .containsEntry("done_count", 1L).containsEntry("total_count", 2L);
                assertThat(todos.get(1)).containsEntry("done_count", 0L).containsEntry("total_count", 0L);
            } finally {
                session.rollback(true);
            }
        }
    }
}
