/**
 * 【项目源码注解】
 *
 * 代码层：持久化实体层
 * 主要职责：描述数据库记录或查询投影对象。
 * 本文件重点：AuditEntry
 * 阅读提示：字段通常对应数据库表或 SQL 查询列。
 */

package com.activityassistant.entity;

public record AuditEntry(String id, String organizationId, String accountId, String action,
                         String resourceType, String resourceId, String detailJson, String traceId,
                         String createdAt) {}
