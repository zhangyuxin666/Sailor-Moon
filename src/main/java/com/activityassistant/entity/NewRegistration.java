// 封装插入报名记录时所需字段。

package com.activityassistant.entity;

public record NewRegistration(String formId, String name, String contact, String extraJson, String createdAt,
                              String identityKey, String requestId, String cancelTokenHash) {}
