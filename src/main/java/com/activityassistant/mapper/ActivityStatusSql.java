package com.activityassistant.mapper;

/** 只读取活动所属组织启用的名称，保留原始状态码供业务判断。 */
final class ActivityStatusSql {
    private ActivityStatusSql() {}

    // activity_classes 每个活动只有一个归属。无配置时返回空值，由前端使用统一中文名称。
    static final String LABEL = """
            (SELECT label FROM activity_public_status WHERE activity_id=a.id) AS status_label
            """;

    static final String BY_ID = """
            SELECT label FROM activity_public_status WHERE activity_id=#{id} AND workflow_status=#{status}
            """;
}
