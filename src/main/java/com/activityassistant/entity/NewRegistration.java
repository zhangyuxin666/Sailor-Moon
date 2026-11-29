package com.activityassistant.entity;

public record NewRegistration(String formId, String name, String contact, String extraJson, String createdAt,
                              String identityKey, String requestId, String cancelTokenHash) {}
