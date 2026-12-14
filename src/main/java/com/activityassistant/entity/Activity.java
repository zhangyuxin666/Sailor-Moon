// 定义活动的类型化持久化记录。

package com.activityassistant.entity;

/** A persisted row from the activities table. */
public record Activity(String id, String userId, String title, String rawInput, String planJson,
                       String status, String createdAt, int version, String cancelledAt, String cancelReason) {}
