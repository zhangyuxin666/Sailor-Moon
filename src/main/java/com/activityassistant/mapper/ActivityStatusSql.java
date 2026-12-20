package com.activityassistant.mapper;

/** 只读取活动所属组织启用的名称，保留原始状态码供业务判断。 */
final class ActivityStatusSql {
    private ActivityStatusSql() {}

    // activity_classes 每个活动只有一个归属。无配置时返回空值，由前端使用统一中文名称。
    static final String LABEL = """
            (SELECT d.label FROM activity_classes link
             JOIN workspace_dictionary d ON d.organization_id=link.organization_id
             WHERE link.activity_id=a.id AND d.code=a.status AND d.enabled) AS status_label
            """;

    // 单条详情按已授权的活动 ID 和本次读取的状态查询，避免并发变更导致名称与状态不符。
    static final String BY_ID = """
            SELECT d.label FROM activity_classes link
            JOIN workspace_dictionary d ON d.organization_id=link.organization_id
            WHERE link.activity_id=#{id} AND d.code=#{status} AND d.enabled
            """;
}
