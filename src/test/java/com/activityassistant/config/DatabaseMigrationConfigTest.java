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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Opt-in PostgreSQL checks. Each scenario creates and removes its own isolated database. */
@EnabledIfSystemProperty(named = "migration.test.jdbc", matches = ".+")
class DatabaseMigrationConfigTest {
    @Test void freshDatabase() throws Exception { verify(null); }
    @Test void legacyMainDatabase() throws Exception { verify("main"); }
    @Test void legacyParticipantDatabase() throws Exception { verify("participant"); }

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
            if (legacy != null) {
                String baseline = new ClassPathResource("db/migration/B19__business_schema.sql")
                        .getContentAsString(StandardCharsets.UTF_8);
                for (String section : baseline.split("(?m)^-- @legacy-migration ")) {
                    String[] parts = section.split("\\R", 2);
                    if (!parts[0].matches("V[0-9]+__[a-z_]+\\.sql")) continue;
                    String filename = parts[0];
                    String contents = parts[1];
                    if ("participant".equals(legacy) && filename.startsWith("V18__")) {
                        filename = "V18__behavior_recompute_index.sql";
                    } else if ("participant".equals(legacy) && filename.startsWith("V19__")) {
                        filename = "V19__account_activity_registration.sql";
                    }
                    if (!filename.equals(parts[0])) contents = new ClassPathResource("db/legacy-participant/" + filename)
                            .getContentAsString(StandardCharsets.UTF_8);
                    Files.writeString(directory.resolve(filename), contents, StandardCharsets.UTF_8);
                }
                Flyway.configure().dataSource(source).schemas(schema)
                        .locations("filesystem:" + directory.toString().replace('\\', '/')).load().migrate();
            }
            var flyway = Flyway.configure().dataSource(source).schemas(schema).load();
            DatabaseMigrationConfig.migrate(flyway);
            // A second startup must pass checksum validation and apply no duplicate DDL.
            DatabaseMigrationConfig.migrate(flyway);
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
