// 定义工作流步骤执行记录的数据结构。

package com.activityassistant.entity;

public record ExecutionStepData(String status, String detail, String phase, String inputJson, String outputJson,
                                String error) {}
