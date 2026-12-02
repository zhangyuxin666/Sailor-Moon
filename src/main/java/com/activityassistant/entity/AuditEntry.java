// 定义审计条目的类型化数据字段。

package com.activityassistant.entity;

public record AuditEntry(String id, String organizationId, String accountId, String action,
                         String resourceType, String resourceId, String detailJson, String createdAt) {}
