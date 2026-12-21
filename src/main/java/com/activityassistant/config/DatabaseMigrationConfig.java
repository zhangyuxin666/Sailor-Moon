// 为新库执行基线迁移，为旧库按原文件名恢复历史迁移，以便 Flyway 校验并补跑。

package com.activityassistant.config;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.Location;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Configuration
public class DatabaseMigrationConfig {
    private static final MigrationVersion BASELINE_VERSION = MigrationVersion.fromVersion("19");
    private static final MigrationVersion LEGACY_BASELINE_VERSION = MigrationVersion.fromVersion("0");
    private static final String BASELINE_RESOURCE = "db/migration/B19__business_schema.sql";

    // 两条分支曾分别发布 V22～V24。默认目录沿用主线编号，工作台脚本为 V25～V27。
    // 已部署另一条分支的库继续使用它原来的顺序，仅在加载资源时交换文件名，不改库内历史。
    private static final Map<String, String> WORKSPACE_ORDER = Map.of(
            "V22__behavior_recompute_index.sql", "V25__behavior_recompute_index.sql",
            "V23__account_activity_registration.sql", "V26__account_activity_registration.sql",
            "V24__ensure_class_chat_compatibility.sql", "V27__ensure_class_chat_compatibility.sql",
            "V25__workspace_access.sql", "V22__workspace_access.sql",
            "V26__organization_rbac.sql", "V23__organization_rbac.sql",
            "V27__workspace_versions.sql", "V24__workspace_versions.sql");

    // 先发布活动状态和入班邀请的分支，在 V31 补齐邮箱登录。
    private static final Map<String, String> ACTIVITY_ORDER = Map.of(
            "V30__activity_public_status.sql", "V29__activity_public_status.sql",
            "V31__class_invitations.sql", "V30__class_invitations.sql",
            "V29__email_login.sql", "V31__email_login.sql");

    @Bean
    FlywayMigrationStrategy databaseMigrationStrategy() {
        return DatabaseMigrationConfig::migrate;
    }

    static void migrate(Flyway flyway) {
        MigrationInfo[] applied = flyway.info().applied();
        // 按已执行脚本名识别分支，不能只比较最大版本号。只执行到 V22 的旧库也沿用这条路径。
        var names = new HashMap<String, String>();
        for (var migration : applied) {
            if ("V22__workspace_access.sql".equals(migration.getScript())) names.putAll(WORKSPACE_ORDER);
            if ("V29__activity_public_status.sql".equals(migration.getScript())) names.putAll(ACTIVITY_ORDER);
        }
        boolean hasLegacyHistory = Arrays.stream(applied)
                .anyMatch(migration -> {
                    if (!migration.isVersioned()) {
                        return false;
                    }
                    String type = migration.getType().name();
                    return ("SQL".equals(type) && migration.getVersion().compareTo(BASELINE_VERSION) <= 0)
                            || ("BASELINE".equals(type) && LEGACY_BASELINE_VERSION.equals(migration.getVersion()));
                });
        if (!hasLegacyHistory && names.isEmpty()) {
            flyway.migrate();
            return;
        }

        try {
            migrateWithHistory(flyway, applied, hasLegacyHistory, names);
        } catch (IOException failure) {
            throw new UncheckedIOException("无法加载历史数据库迁移脚本", failure);
        }
    }

    private static void migrateWithHistory(Flyway flyway, MigrationInfo[] applied,
                                           boolean legacy, Map<String, String> names) throws IOException {
        Path directory = Files.createTempDirectory("activity-flyway-");
        var scripts = new ArrayList<Path>();
        try {
            var config = flyway.getConfiguration();
            var locations = new ArrayList<>(Arrays.asList(config.getLocations()));
            if (!names.isEmpty()) {
                // 只替换默认迁移目录，保留其他配置的位置。复制原字节以便 Flyway 核对历史校验和。
                var resolver = new PathMatchingResourcePatternResolver(config.getClassLoader());
                var resources = resolver.getResources("classpath:db/migration/*.sql");
                if (resources.length == 0) throw new IOException("未找到数据库迁移资源");
                for (var resource : resources) {
                    String name = java.util.Objects.requireNonNull(resource.getFilename());
                    Path file = directory.resolve(names.getOrDefault(name, name));
                    scripts.add(file);
                    try (var input = resource.getInputStream()) {
                        Files.copy(input, file);
                    }
                }
                locations.remove(new Location("classpath:db/migration"));
            }
            if (legacy) restoreLegacyScripts(applied, directory, scripts, config.getClassLoader());
            locations.add(new Location("filesystem:" + directory.toString().replace('\\', '/')));
            Flyway.configure(config.getClassLoader())
                    .configuration(config)
                    .locations(locations.toArray(Location[]::new))
                    // Some older development databases applied search migrations before
                    // the restored class-chat migrations. Let the legacy repair path fill
                    // those gaps without deleting or rebuilding business data.
                    .outOfOrder(legacy || names.containsKey("V25__workspace_access.sql") || config.isOutOfOrder())
                    .load()
                    .migrate();
        } finally {
            for (Path script : scripts) Files.deleteIfExists(script);
            Files.deleteIfExists(directory);
        }
    }

    // V19 基线以前逐版升级的库按已执行的文件名恢复脚本，仍由 Flyway 验证每一条历史校验和。
    private static void restoreLegacyScripts(MigrationInfo[] history, Path directory,
                                             List<Path> scripts, ClassLoader loader) throws IOException {
        String baseline = new ClassPathResource(BASELINE_RESOURCE, loader).getContentAsString(StandardCharsets.UTF_8);
        var alternativeScripts = Set.of("V18__behavior_recompute_index.sql", "V13__wechat_mp.sql",
                "V19__account_activity_registration.sql");
        var appliedAlternatives = new HashMap<String, String>();
        for (var applied : history) {
            if (applied.getVersion() != null && alternativeScripts.contains(applied.getScript())) {
                appliedAlternatives.put(applied.getVersion().getVersion(), applied.getScript());
            }
        }
        // 分隔标记后的每段内容按原样恢复，供 Flyway 对照旧库迁移记录的校验和。
        for (String section : baseline.split("(?m)^-- @legacy-migration ")) {
            String[] parts = section.split("\\R", 2);
            if (!parts[0].matches("V[0-9]+__[a-z_]+\\.sql")) {
                continue;
            }
            String version = parts[0].substring(1, parts[0].indexOf("__"));
            String filename = appliedAlternatives.getOrDefault(version, parts[0]);
            String contents = filename.equals(parts[0]) ? parts[1]
                    : new ClassPathResource("db/legacy-participant/" + filename, loader)
                            .getContentAsString(StandardCharsets.UTF_8);
            // 旧微信分支的 V13 只添加登录字段，缺少基线中的大屏通知函数和五个触发器。
            // 在 V27 之后补跑原分析 SQL，不占用下一次公共迁移 V28，也不重复执行微信迁移。
            if ("V13__wechat_mp.sql".equals(filename)) {
                Path analytics = directory.resolve("V27.1__analytics_notify.sql");
                scripts.add(analytics);
                Files.writeString(analytics, parts[1], StandardCharsets.UTF_8);
            }
            Path script = directory.resolve(filename);
            scripts.add(script);
            Files.writeString(script, contents, StandardCharsets.UTF_8);
        }
    }
}
