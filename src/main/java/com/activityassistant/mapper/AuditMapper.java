/**
 * 【项目源码注解】
 *
 * 代码层：数据访问层
 * 主要职责：集中编写 MyBatis SQL，完成数据库读写。
 * 本文件重点：AuditMapper
 * 阅读提示：阅读 SQL 的 WHERE、JOIN 和事务锁条件。
 */

package com.activityassistant.mapper;

import com.activityassistant.entity.AuditEntry;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

// 由 MyBatis 创建接口代理，沿用当前事务连接。这里不自行提交，交由外层事务决定。
@Mapper
public interface AuditMapper {
    // 通过 AuditEntry 的属性绑定 SQL 参数。resourceId 标记操作对象，traceId 用于与请求日志关联。
    @Insert("""
            INSERT INTO audit_logs (id, organization_id, account_id, action,
                                    resource_type, resource_id, detail_json, trace_id, created_at)
            VALUES (#{id}, #{organizationId}, #{accountId}, #{action},
                    #{resourceType}, #{resourceId}, #{detailJson}, #{traceId}, #{createdAt})
            """)
    void insert(AuditEntry entry);
}
