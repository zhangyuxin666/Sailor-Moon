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

// 把各业务模块的审计统一写入 audit_logs。接口请求日志由另一条链路记录，两者用途不同。
@Service
public class AuditService {
    private final AuditMapper mapper;
    private final ObjectMapper objectMapper;

    // Spring 注入 MyBatis 映射器和全局 JSON 序列化器。
    public AuditService(AuditMapper mapper, ObjectMapper objectMapper) {
        this.mapper = mapper;
        this.objectMapper = objectMapper;
    }

    // 调用方负责挑选允许记录的字段。此处会把 detail 原样转为 JSON，不能把整个请求或密码传入。
    public void write(String action, String accountId, String organizationId,
                      String resourceType, String resourceId, Map<String, ?> detail) {
        String json = null;
        try {
            // 没有附加信息时保留空值，有附加信息才做 JSON 编码。
            if (detail != null) json = objectMapper.writeValueAsString(detail);
        } catch (JsonProcessingException exception) {
            // 附加信息序列化失败时用空对象兜底，仍保留动作、账号、组织和时间。
            json = "{}";
        }
        // 生成独立审计编号，携带当前请求的 traceId，便于从业务操作定位到同一次请求的日志。
        mapper.insert(new AuditEntry(Ids.shortId(), organizationId, accountId, action,
                resourceType, resourceId, json, TraceContext.current(), LocalDateTime.now().toString()));
    }
}
