package com.activityassistant.service;

import com.activityassistant.dto.ApiModels;
import com.activityassistant.mapper.AuditMapper;
import com.activityassistant.mapper.AuthMapper;
import com.activityassistant.mapper.ClassroomMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.security.PasswordHasher;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.Ids;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.LocalCacheScope;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfSystemProperty(named = "workspace.test.jdbc", matches = ".+")
class ClassInvitationDatabaseTest {
    @Test void teachersCanAddStudentsAndParticipantsCanJoinOnlyTheirOrganization() {
        var source = new DriverManagerDataSource(System.getProperty("workspace.test.jdbc"),
                System.getProperty("workspace.test.user","activity"),System.getProperty("workspace.test.password","activity"));
        var config = new Configuration(new Environment("test",new JdbcTransactionFactory(),source));
        config.setLocalCacheScope(LocalCacheScope.STATEMENT);
        config.addMapper(ClassroomMapper.class);
        config.addMapper(AuthMapper.class);
        config.addMapper(AuditMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession(false)) {
            var db = session.getMapper(ClassroomMapper.class);
            var audit = new AuditService(session.getMapper(AuditMapper.class),new ObjectMapper());
            var hasher = new PasswordHasher();
            var auth = new AuthService(session.getMapper(AuthMapper.class),hasher,null,audit);
            var service = new ClassroomService(db,null,auth,audit,null,null,null);
            try {
                String org = Ids.shortId(), teacher = Ids.shortId(), student = Ids.shortId(), room = Ids.shortId();
                var manager = new AccountPrincipal(auth.createAccount(teacher,teacher,"test-only","manager",""),
                        teacher,teacher,"","manager","active","now",0);
                var participant = new AccountPrincipal(auth.createAccount(student,student,"test-only","participant",""),
                        student,student,"","participant","active","now",0);
                db.insertOrganization(org,"QA",manager.id(),"now");
                db.addOrganizationOwner(org,manager.id(),"now");
                db.insertClass(room,"QA",manager.id(),"now");
                db.linkOrganization(room,org);
                assertThat(service.invitation(manager,room)).isEmpty();
                assertThatThrownBy(() -> service.changeInvitation(participant,room,true)).isInstanceOf(ApiException.class);
                var code = (String) service.changeInvitation(manager,room,true).get("code");
                assertThat(service.joinByCode(participant,code,null)).containsEntry("class_id",room);
                assertThat(db.joinedClasses(participant.id())).isEmpty();
                assertThatThrownBy(() -> service.joinByCode(participant,code,"wrong")).isInstanceOf(ApiException.class);
                service.joinByCode(participant,code,room);
                service.joinByCode(participant,code,room);
                assertThat(db.joinedClasses(participant.id())).hasSize(1);
                var next = (String) service.changeInvitation(manager,room,true).get("code");
                assertThatThrownBy(() -> service.joinByCode(participant,code,room)).isInstanceOf(ApiException.class);
                service.changeInvitation(manager,room,false);
                assertThatThrownBy(() -> service.joinByCode(participant,next,room)).isInstanceOf(ApiException.class);
                var item = new ApiModels.RosterMember(Ids.shortId(),"同学","0123","temporary-test");
                service.addStudent(manager,room,item);
                assertThatThrownBy(() -> service.addStudent(manager,room,item)).isInstanceOf(ApiException.class);
                assertThat(db.listClassMembers(room)).hasSize(2);
                assertThat(hasher.verify(item.password(),(String) db.lockAccountRow(item.username()).get("password_hash"))).isTrue();
                String other = Ids.shortId();
                db.insertOrganization(other,"QA2",manager.id(),"now");
                db.insertClass(other,"QA2",manager.id(),"now");
                db.linkOrganization(other,other);
                db.issueInvite(other,other,"OTHERCLASS01");
                assertThatThrownBy(() -> service.joinByCode(participant,"OTHERCLASS01",other)).isInstanceOf(ApiException.class);
                assertThat(db.listClassMembers(other)).isEmpty();
            } finally {
                session.rollback(true);
            }
        }
    }
}
