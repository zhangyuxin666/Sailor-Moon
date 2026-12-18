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

@Mapper
public interface AuditMapper {
    @Insert("""
            INSERT INTO audit_logs (id, organization_id, account_id, action,
                                    resource_type, resource_id, detail_json, trace_id, created_at)
            VALUES (#{id}, #{organizationId}, #{accountId}, #{action},
                    #{resourceType}, #{resourceId}, #{detailJson}, #{traceId}, #{createdAt})
            """)
    void insert(AuditEntry entry);
}
