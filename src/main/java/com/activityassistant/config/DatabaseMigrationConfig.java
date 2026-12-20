// 为新库执行基线迁移，为旧库按原文件名恢复历史迁移，以便 Flyway 校验并补跑。

package com.activityassistant.config;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;

@Configuration
public class DatabaseMigrationConfig {
    private static final MigrationVersion BASELINE_VERSION = MigrationVersion.fromVersion("19");
    private static final MigrationVersion LEGACY_BASELINE_VERSION = MigrationVersion.fromVersion("0");
    private static final String BASELINE_RESOURCE = "db/migration/B19__business_schema.sql";

    @Bean
    FlywayMigrationStrategy databaseMigrationStrategy() {
        return DatabaseMigrationConfig::migrate;
    }

    static void migrate(Flyway flyway) {
        boolean hasLegacyHistory = Arrays.stream(flyway.info().applied())
                .anyMatch(migration -> {
                    if (!migration.isVersioned()) {
                        return false;
                    }
                    String type = migration.getType().name();
                    return ("SQL".equals(type) && migration.getVersion().compareTo(BASELINE_VERSION) <= 0)
                            || ("BASELINE".equals(type) && LEGACY_BASELINE_VERSION.equals(migration.getVersion()));
                });
        if (!hasLegacyHistory) {
            flyway.migrate();
            return;
        }

        // Existing databases still need the original filenames and checksums. Recreate the
        // original versioned resources only for their migration run.
        try {
            migrateWithLegacyScripts(flyway);
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot load the pre-baseline database migrations", failure);
        }
    }

    private static void migrateWithLegacyScripts(Flyway flyway) throws IOException {
        String baseline = new ClassPathResource(BASELINE_RESOURCE, flyway.getConfiguration().getClassLoader())
                .getContentAsString(StandardCharsets.UTF_8);
        Path directory = Files.createTempDirectory("activity-flyway-v19-");
        var scripts = new ArrayList<Path>();
        // The participant branch used V18/V19 before the class-chat baseline was merged.
        // Restore its original bytes when validating that branch's existing databases.
        var participantScripts = java.util.Set.of("V18__behavior_recompute_index.sql", "V19__account_activity_registration.sql");
        var appliedParticipantScripts = new java.util.HashMap<String, String>();
        for (var applied : flyway.info().applied()) {
            if (applied.getVersion() != null && participantScripts.contains(applied.getScript())) {
                appliedParticipantScripts.put(applied.getVersion().getVersion(), applied.getScript());
            }
        }
        try {
            // 分隔标记后的每段内容按原样恢复，供 Flyway 对照旧库迁移记录的校验和。
            for (String section : baseline.split("(?m)^-- @legacy-migration ")) {
                String[] parts = section.split("\\R", 2);
                if (!parts[0].matches("V[0-9]+__[a-z_]+\\.sql")) {
                    continue;
                }
                String version = parts[0].substring(1, parts[0].indexOf("__"));
                String filename = appliedParticipantScripts.getOrDefault(version, parts[0]);
                String contents = filename.equals(parts[0]) ? parts[1]
                        : new ClassPathResource("db/legacy-participant/" + filename, flyway.getConfiguration().getClassLoader())
                                .getContentAsString(StandardCharsets.UTF_8);
                Path script = directory.resolve(filename);
                scripts.add(script);
                Files.writeString(script, contents, StandardCharsets.UTF_8);
            }
            var locations = new ArrayList<>(Arrays.asList(flyway.getConfiguration().getLocations()));
            locations.add(new Location("filesystem:" + directory.toString().replace('\\', '/')));
            Flyway.configure(flyway.getConfiguration().getClassLoader())
                    .configuration(flyway.getConfiguration())
                    .locations(locations.toArray(Location[]::new))
                    // Some older development databases applied search migrations before
                    // the restored class-chat migrations. Let the legacy repair path fill
                    // those gaps without deleting or rebuilding business data.
                    .outOfOrder(true)
                    .load()
                    .migrate();
        } finally {
            for (Path script : scripts) {
                Files.deleteIfExists(script);
            }
            Files.deleteIfExists(directory);
        }
    }
}
