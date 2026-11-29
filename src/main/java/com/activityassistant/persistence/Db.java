package com.activityassistant.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 轻量 JDBC 访问器。
 *
 * <p>项目主体已迁移到 MyBatis（见同包的 *Mapper 接口），本类只保留给仍按
 * SQL 片段方式书写的模块使用（目前是班级群聊 ClassChatService），
 * 避免为此单独维护一套 Mapper XML。</p>
 */
@Component
public class Db {

    private final JdbcTemplate jdbc;

    public Db(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 返回全部行，无结果时为空表。 */
    public List<Map<String, Object>> list(String sql, Object... args) {
        return jdbc.queryForList(sql, args);
    }

    /** 至多一行；多于一行视为编程错误。 */
    public Optional<Map<String, Object>> one(String sql, Object... args) {
        List<Map<String, Object>> rows = list(sql, args);
        if (rows.size() > 1) {
            throw new IllegalStateException("查询返回了 " + rows.size() + " 行，期望至多 1 行：" + sql);
        }
        return rows.stream().findFirst();
    }

    /** 必须有且只有一行。 */
    public Map<String, Object> required(String sql, Object... args) {
        return one(sql, args).orElseThrow(() -> new IllegalStateException("查询没有返回任何行：" + sql));
    }

    /** 执行 INSERT / UPDATE / DELETE，返回受影响行数。 */
    public int update(String sql, Object... args) {
        return jdbc.update(sql, args);
    }
}
