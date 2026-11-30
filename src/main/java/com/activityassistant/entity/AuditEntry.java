package com.activityassistant.entity;

public record AuditEntry(String id, String organizationId, String accountId, String action,
                         String resourceType, String resourceId, String detailJson, String createdAt) {}
