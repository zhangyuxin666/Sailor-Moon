package com.activityassistant.config;

import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.util.HashMap;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

class MigrationVersionTest {
    // 默认 CI 即使未连接 PostgreSQL，也要在打包前发现不同分支使用了同一个版本号。
    @Test void versionedSqlFilesHaveUniqueFlywayVersions() throws Exception {
        var scripts = new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/V*.sql");
        assertThat(scripts).isNotEmpty();
        var seen = new HashMap<MigrationVersion,String>();
        for (var script : scripts) {
            String name = Objects.requireNonNull(script.getFilename());
            int separator = name.indexOf("__");
            assertThat(separator).as("迁移文件名 %s 缺少版本号或双下划线", name).isGreaterThan(1);
            var version = MigrationVersion.fromVersion(name.substring(1, separator));
            String previous = seen.putIfAbsent(version, name);
            assertThat(previous).as("迁移版本 %s 重复：%s 和 %s", version, previous, name).isNull();
        }
    }
}
