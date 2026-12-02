// 审计日志的写入和查询 SQL。

package com.activityassistant.mapper;

import com.activityassistant.entity.AuditEntry;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface AuditMapper {
    @Insert("""
            INSERT INTO audit_logs (id, organization_id, account_id, action,
                                    resource_type, resource_id, detail_json, created_at)
            VALUES (#{id}, #{organizationId}, #{accountId}, #{action},
                    #{resourceType}, #{resourceId}, #{detailJson}, #{createdAt})
            """)
    void insert(AuditEntry entry);
}
