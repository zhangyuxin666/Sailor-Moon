/**
 * 【项目源码注解】
 *
 * 代码层：业务服务层
 * 主要职责：实现权限、业务规则、事务和跨模块流程编排。
 * 本文件重点：AuditService
 * 阅读提示：从 public 方法开始，再追踪 mapper 和外部服务。
 */

package com.activityassistant.service;

import com.activityassistant.entity.AuditEntry;
import com.activityassistant.mapper.AuditMapper;
import com.activityassistant.support.Ids;
import com.activityassistant.support.TraceContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Map;

@Service
public class AuditService {
    private final AuditMapper mapper;
    private final ObjectMapper objectMapper;

    public AuditService(AuditMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }
    //业务审计日志记录
    public void write(String action, String accountId, String organizationId,
                      String resourceType, String resourceId, Map<String, ?> detail) {
        String json = null;
        try {
            if (detail != null) json = objectMapper.writeValueAsString(detail);
        } catch (JsonProcessingException exception) {
            json = "{}";
        }
        mapper.insert(new AuditEntry(Ids.shortId(), organizationId, accountId, action,
                resourceType, resourceId, json, TraceContext.current(), LocalDateTime.now().toString()));
    }
}
