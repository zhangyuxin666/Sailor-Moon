package com.activityassistant.entity;

public record ExecutionStepData(String status, String detail, String phase, String inputJson, String outputJson,
                                String error) {}
