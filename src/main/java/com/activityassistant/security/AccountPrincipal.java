// 定义已认证账号身份和角色判断。

package com.activityassistant.security;

import java.util.LinkedHashMap;
import java.util.Map;

// 认证成功后在请求中传递的只读账号快照。基础角色和强制改密状态来自数据库。
public record AccountPrincipal(
        String id,
        String username,
        String displayName,
        String studentNo,
        String role,
        String status,
        String createdAt,
        int forcePasswordChange,
        Integer appearanceIndex,
        long appearanceVersion
) {
    public AccountPrincipal(String id, String username, String displayName, String studentNo, String role,
                            String status, String createdAt, int forcePasswordChange) {
        this(id, username, displayName, studentNo, role, status, createdAt, forcePasswordChange, null, 0);
    }

    // 显式组装允许返回给浏览器的字段，避免把数据库整行及密码摘要序列化到响应中。
    public Map<String, Object> toPublicMap() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("username", username);
        result.put("display_name", displayName);
        result.put("student_no", studentNo);
        result.put("role", role);
        result.put("status", status);
        result.put("created_at", createdAt);
        result.put("force_password_change", forcePasswordChange);
        result.put("appearance_index", appearanceIndex);
        result.put("appearance_version", appearanceVersion);
        return result;
    }

    // 这里只判断管理者基础角色。对某个组织是否有权操作仍要查该组织的成员和授权关系。
    public boolean isManager() {
        return "manager".equals(role);
    }
}
