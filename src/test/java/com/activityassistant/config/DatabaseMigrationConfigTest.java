package com.activityassistant.config;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** 每个场景使用独立的临时 PostgreSQL 数据库。通过系统属性指定测试实例。 */
@EnabledIfSystemProperty(named = "migration.test.jdbc", matches = ".+")
class DatabaseMigrationConfigTest {
    @Test void freshDatabase() throws Exception { verify(null); }
    @Test void legacyMainDatabase() throws Exception { verify("main"); }
    @Test void legacyParticipantDatabase() throws Exception { verify("participant"); }

    @Test void legacyWechatDatabase() throws Exception { verify("wechat"); }
    @Test void conflictingChecksumIsRejected() throws Exception { verify("damaged"); }
    @Test void existingWorkspaceDatabase() throws Exception { verify("workspace24"); }
    @Test void existingParticipantDatabase() throws Exception { verify("participant24"); }
    @Test void partiallyMigratedParticipantDatabase() throws Exception { verify("participant22"); }
    @Test void existingActivityDatabase() throws Exception { verify("participant29"); }
    @Test void existingWorkspaceWithInvitations() throws Exception { verify("workspace30"); }

    // 使用合并前真实的文件名和原始字节，构造已经部署过的两条迁移历史。
    private void installBranch(Path directory, DriverManagerDataSource source, String branch) throws Exception {
        var names = new ArrayList<>(List.of(
                "B19__business_schema.sql", "V20__elasticsearch_search.sql", "V21__observability_logs.sql"));
        boolean participant = branch.startsWith("participant");
        boolean activityFirst = branch.endsWith("29") || branch.endsWith("30");
        if (activityFirst) {
            names.addAll(List.of("V22__behavior_recompute_index.sql", "V23__account_activity_registration.sql",
                    "V24__ensure_class_chat_compatibility.sql", "V25__workspace_access.sql",
                    "V26__organization_rbac.sql", "V27__workspace_versions.sql", "V28__global_search_entities.sql",
                    "V30__activity_public_status.sql"));
            if (branch.endsWith("30")) names.add("V31__class_invitations.sql");
        } else if (participant) {
            names.add("V22__behavior_recompute_index.sql");
            if (branch.endsWith("24")) {
                names.add("V23__account_activity_registration.sql");
                names.add("V24__ensure_class_chat_compatibility.sql");
            }
        } else {
            names.addAll(List.of("V25__workspace_access.sql", "V26__organization_rbac.sql",
                    "V27__workspace_versions.sql"));
        }
        for (String name : names) {
            String original = !participant ? name.replace("V25__", "V22__").replace("V26__", "V23__")
                    .replace("V27__", "V24__") : name;
            if (activityFirst) {
                if (!participant && name.matches("V2[234]__.*"))
                    original = "V" + (Integer.parseInt(name.substring(1, 3)) + 3) + name.substring(3);
                original = original.replace("V30__", "V29__").replace("V31__", "V30__");
            }
            Path file = directory.resolve(original);
            Files.write(file, new ClassPathResource("db/migration/" + name).getContentAsByteArray());
            if ("damaged".equals(branch) && original.startsWith("V22__")) {
                // 只在测试库中构造不同的历史校验和，确认兼容逻辑不会静默跳过校验。
                Files.writeString(file,"\n-- unexpected change\n",java.nio.file.StandardOpenOption.APPEND);
            }
        }
        Flyway.configure().dataSource(source).locations("filesystem:" + directory.toString().replace('\\', '/'))
                .load().migrate();
    }

    private void verify(String legacy) throws Exception {
        String database = "migration_test_" + UUID.randomUUID().toString().replace("-", "");
        String schema = "public";
        String adminUrl = System.getProperty("migration.test.jdbc");
        var admin = new JdbcTemplate(new DriverManagerDataSource(adminUrl,
                System.getProperty("migration.test.user", "activity"), System.getProperty("migration.test.password", "activity")));
        String testUrl = adminUrl.replaceFirst("/[^/?]+(?=\\?|$)", "/" + database);
        var source = new DriverManagerDataSource(testUrl,
                System.getProperty("migration.test.user", "activity"), System.getProperty("migration.test.password", "activity"));
        var db = new JdbcTemplate(source);
        Path directory = Files.createTempDirectory("migration-test-");
        try {
            admin.execute("CREATE DATABASE " + database);
            boolean deployed = legacy != null && (legacy.matches("(workspace|participant)(22|24|29|30)") || legacy.equals("damaged"));
            if (deployed) {
                installBranch(directory, source, legacy);
                db.update("""
                        insert into accounts(id,username,display_name,password_hash,role,status,created_at)
                        values ('u','existing','原账号','existing-hash','participant','active','now')
                        """);
                if ("workspace24".equals(legacy)) {
                    db.update("insert into organizations values ('o','原组织','owner','now')");
                    db.update("insert into organization_members values ('o','u','participant','now')");
                    db.update("insert into workspace_roles(organization_id,id,name,role_key) values ('o','r','班委','leader')");
                    db.update("insert into workspace_grants values ('o','u','r')");
                    db.update("insert into workspace_role_menu values ('o','r','activities')");
                    db.update("insert into private_contacts(account_id,ciphertext) values ('u','original-ciphertext')");
                } else if ("participant24".equals(legacy)) {
                    db.update("""
                            insert into registrations(form_id,name,contact,created_at,account_id)
                            values ('f','原报名','test','now','u')
                            """);
                }
            } else if (legacy != null) {
                String baseline = new ClassPathResource("db/migration/B19__business_schema.sql")
                        .getContentAsString(StandardCharsets.UTF_8);
                for (String section : baseline.split("(?m)^-- @legacy-migration ")) {
                    String[] parts = section.split("\\R", 2);
                    if (!parts[0].matches("V[0-9]+__[a-z_]+\\.sql")) continue;
                    String filename = parts[0];
                    String contents = parts[1];
                    if ("wechat".equals(legacy) && filename.startsWith("V13__")) {
                        filename = "V13__wechat_mp.sql";
                    } else if ("participant".equals(legacy) && filename.startsWith("V18__")) {
                        filename = "V18__behavior_recompute_index.sql";
                    } else if ("participant".equals(legacy) && filename.startsWith("V19__")) {
                        filename = "V19__account_activity_registration.sql";
                    }
                    if (!filename.equals(parts[0])) contents = new ClassPathResource("db/legacy-participant/" + filename)
                            .getContentAsString(StandardCharsets.UTF_8);
                    Files.writeString(directory.resolve(filename), contents, StandardCharsets.UTF_8);
                    if ("V13__wechat_mp.sql".equals(filename)) break;
                }
                Flyway.configure().dataSource(source).schemas(schema)
                        .locations("filesystem:" + directory.toString().replace('\\', '/')).load().migrate();
            }
            String historySql = "select * from flyway_schema_history order by installed_rank";
            var before = legacy != null ? db.queryForList(historySql) : List.of();
            var flyway = Flyway.configure().dataSource(source).schemas(schema).load();
            if ("damaged".equals(legacy)) {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> DatabaseMigrationConfig.migrate(flyway))
                        .isInstanceOf(org.flywaydb.core.api.exception.FlywayValidateException.class)
                        .hasMessageContaining("checksum mismatch");
                assertThat(db.queryForList(historySql)).isEqualTo(before);
                return;
            }
            DatabaseMigrationConfig.migrate(flyway);
            var upgraded = db.queryForList(historySql);
            // 再次启动必须通过校验，并且不能重写历史或重复执行任何脚本。
            DatabaseMigrationConfig.migrate(Flyway.configure().dataSource(source).schemas(schema).load());
            assertThat(db.queryForList(historySql)).isEqualTo(upgraded);
            assertThat(upgraded.subList(0,before.size())).isEqualTo(before);
            assertThat(db.queryForObject("select count(*) from information_schema.tables where table_schema='public' "
                    + "and table_name in ('activity_public_status','class_invitations','email_login_challenges')",
                    Integer.class)).isEqualTo(3);
            assertThat(db.queryForObject("select count(*) from flyway_schema_history where success and version='28'",
                    Integer.class)).isEqualTo(1);
            assertThat(db.queryForObject("select count(*) from workspace_menu where permission='school:activity:list'",
                    Integer.class)).isEqualTo(1);
            assertThat(db.queryForObject("""
                    select count(*) from pg_trigger where tgname in ('trg_analytics_activities','trg_analytics_tasks',
                       'trg_analytics_registrations','trg_analytics_check_ins','trg_analytics_feedback')
                    """,Integer.class)).isEqualTo(5);
            if ("wechat".equals(legacy)) {
                assertThat(db.queryForObject("select checksum from flyway_schema_history where version='13'",
                        Integer.class)).isEqualTo(-520533945);
                assertThat(db.queryForObject("""
                        select count(*) from information_schema.columns where table_schema='public'
                        and table_name='wechat_login_states' and column_name='subject'
                        """,Integer.class)).isEqualTo(1);
            }
            if (deployed) {
                assertThat(db.queryForObject("select appearance_index is null and appearance_version = 0 from accounts where id='u'",
                        Boolean.class)).isTrue();
                assertThat(db.queryForObject("select password_hash from accounts where id='u'",String.class))
                        .isEqualTo("existing-hash");
                if ("workspace24".equals(legacy)) {
                    assertThat(db.queryForObject("select permission from workspace_access where account_id='u'",String.class))
                            .isEqualTo("school:activity:list");
                    assertThat(db.queryForObject("select ciphertext from private_contacts where account_id='u'",String.class))
                            .isEqualTo("original-ciphertext");
                } else if ("participant24".equals(legacy)) {
                    assertThat(db.queryForObject("select name from registrations where account_id='u'",String.class))
                            .isEqualTo("原报名");
                }
            }
            assertThat(db.queryForObject("SELECT count(*) FROM information_schema.columns WHERE table_schema=? "
                    + "AND table_name='registrations' AND column_name='account_id'", Integer.class, schema)).isEqualTo(1);
            assertThat(db.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_schema=? "
                    + "AND table_name IN ('class_chat_messages','search_sync_outbox','operation_logs')", Integer.class, schema)).isEqualTo(3);
            assertThat(db.queryForObject("SELECT count(*) FROM pg_indexes WHERE schemaname=? "
                    + "AND indexname='ix_behavior_events_account_occurred'", Integer.class, schema)).isEqualTo(1);
        } finally {
            if (!database.matches("migration_test_[a-f0-9]{32}")) throw new IllegalStateException("Invalid test database");
            admin.execute("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)");
            try (var files = Files.list(directory)) {
                for (Path file : files.toList()) Files.delete(file);
            }
            Files.delete(directory);
        }
    }
}
