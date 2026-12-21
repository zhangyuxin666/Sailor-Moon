// 账号管理、所属组织与账号变更 SQL。

package com.activityassistant.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Mapper
public interface AccountAdministrationMapper {
    // 按本人账号检查隐私协议记录，供登录状态接口展示。
    @Select("""
            SELECT 1
            FROM privacy_consents
            WHERE account_id=#{accountId} AND policy_version='1.0'
            """)
    Integer findConsentRow(@Param("accountId") String accountId);

    // 将空查询结果转成 Optional，让调用方判断是否已同意。
    default Optional<Integer> findConsent(String accountId) {
        return Optional.ofNullable(findConsentRow(accountId));
    }

    // 目标必须是本组织启用的参与者，操作者必须是该组织的所有者或管理者。
    // NOT EXISTS 排除同时加入其他组织的目标，防止一个组织的管理员影响其在其他组织的登录。行锁配合重置事务使用。
    @Select("""
            SELECT 1
            FROM accounts a JOIN organization_members om ON om.account_id=a.id
            WHERE a.id=#{accountId} AND a.role='participant' AND a.status='active' AND om.organization_id=#{organizationId} AND EXISTS (SELECT 1
            FROM organization_members manager_membership
            WHERE manager_membership.organization_id=om.organization_id AND manager_membership.account_id=#{managerId} AND manager_membership.role IN ('owner','manager')) AND NOT EXISTS (SELECT 1
            FROM organization_members other_membership
            WHERE other_membership.account_id=a.id AND other_membership.organization_id<>om.organization_id)
            FOR UPDATE OF a
            """)
    Integer lockResetTargetRow(@Param("accountId") String accountId, @Param("organizationId") String organizationId, @Param("managerId") String managerId);

    // 没有符合所有限制的目标行时返回空值，业务层据此拒绝改密。
    default Optional<Integer> lockResetTarget(String accountId, String organizationId, String managerId) {
        return Optional.ofNullable(lockResetTargetRow(accountId, organizationId, managerId));
    }

    // 重复同意协议时更新版本、时间和地址，避免同一账号出现重复同意记录。
    @Insert("""
            INSERT INTO privacy_consents (account_id, policy_version, accepted_at, ip_address)
            VALUES (#{accountId}, '1.0', #{now}, #{ip})
            ON CONFLICT (account_id) DO UPDATE
            SET policy_version='1.0', accepted_at=EXCLUDED.accepted_at, ip_address=EXCLUDED.ip_address
            """)
    void saveConsent(@Param("accountId") String accountId, @Param("now") String now, @Param("ip") String ip);

    // 按组织过滤并先显示最新审计，limit 来自服务层限制后的值。
    @Select("""
            SELECT *
            FROM audit_logs
            WHERE organization_id=#{organizationId}
            ORDER BY created_at DESC LIMIT #{limit}
            """)
    List<Map<String, Object>> listAuditLogs(@Param("organizationId") String organizationId, @Param("limit") int limit);

    // 导出登录绑定方式，只在电话登录时返回号码。此处数据与加密的紧急联系电话分开。
    @Select("""
            SELECT provider, CASE WHEN provider='phone' THEN subject END AS phone
            FROM account_login_methods
            WHERE account_id=#{accountId}
            """)
    List<Map<String, Object>> listLoginMethods(@Param("accountId") String accountId);

    // 通过班级成员关系导出当前账号实际加入的班级。
    @Select("""
            SELECT c.id, c.name
            FROM class_members cm JOIN classes c ON c.id=cm.class_id
            WHERE cm.account_id=#{accountId}
            """)
    List<Map<String, Object>> listClasses(@Param("accountId") String accountId);

    // 作业导出仅选当前账号的提交情况，不关联班内其他同学的提交详情。
    @Select("""
            SELECT t.title, ta.status, ta.note, ta.original_filename, ta.submitted_at
            FROM todo_assignees ta JOIN todos t ON t.id=ta.todo_id
            WHERE ta.account_id=#{accountId}
            """)
    List<Map<String, Object>> listSubmissions(@Param("accountId") String accountId);

    // 导出协议版本和同意时间，避免把完整记录直接返回前端。
    @Select("""
            SELECT policy_version, accepted_at
            FROM privacy_consents
            WHERE account_id=#{accountId}
            """)
    List<Map<String, Object>> listConsents(@Param("accountId") String accountId);

    // 注销时先锁账号，避免并发请求在清理期间重新写入依赖该账号的记录。
    @Select("""
            SELECT 1
            FROM accounts
            WHERE id=#{accountId} FOR UPDATE
            """)
    Integer lockAccountRow(@Param("accountId") String accountId);

    // 将锁定对象不存在的情况表达为空值。
    default Optional<Integer> lockAccount(String accountId) {
        return Optional.ofNullable(lockAccountRow(accountId));
    }

    // 获取当前账号对应的存储键，供存储服务定位实际附件。
    @Select("""
            SELECT storage_key
            FROM file_assets
            WHERE account_id=#{accountId}
            """)
    List<Map<String, Object>> listFileKeys(@Param("accountId") String accountId);

    // 注销前读取全部所属组织，服务层会为每个组织各留一条审计。
    @Select("""
            SELECT organization_id
            FROM organization_members
            WHERE account_id=#{accountId}
            """)
    List<Map<String, Object>> listOrganizations(@Param("accountId") String accountId);

    // 删除此账号所有设备的会话，旧 JWT 不能再通过数据库核验。
    @Delete("""
            DELETE
            FROM auth_sessions
            WHERE account_id=#{accountId}
            """)
    void deleteSessions(@Param("accountId") String accountId);

    // 清除已绑定的登录方式，避免原绑定继续引用已注销账号。
    @Delete("""
            DELETE
            FROM account_login_methods
            WHERE account_id=#{accountId}
            """)
    void deleteLoginMethods(@Param("accountId") String accountId);

    // 清理尚未失效或尚未使用的手机号验证记录。
    @Delete("""
            DELETE
            FROM phone_login_challenges
            WHERE account_id=#{accountId}
            """)
    void deletePhoneChallenges(@Param("accountId") String accountId);

    // 清除指向当前账号的微信绑定状态。
    @Delete("""
            DELETE
            FROM wechat_login_states
            WHERE binding_account_id=#{accountId}
            """)
    void deleteWechatStates(@Param("accountId") String accountId);

    // 删除该账号的隐私同意记录。
    @Delete("""
            DELETE
            FROM privacy_consents
            WHERE account_id=#{accountId}
            """)
    void deleteConsents(@Param("accountId") String accountId);

    // 取消班级成员关系，后续按本人班级计算范围时将不再匹配。
    @Delete("""
            DELETE
            FROM class_members
            WHERE account_id=#{accountId}
            """)
    void deleteClassMemberships(@Param("accountId") String accountId);

    // 清除分配给本人的作业关联，保留班级作业主体。
    @Delete("""
            DELETE
            FROM todo_assignees
            WHERE account_id=#{accountId}
            """)
    void deleteAssignments(@Param("accountId") String accountId);

    // 清理附件对应的数据库元数据。实际文件由服务层调用存储组件处理。
    @Delete("""
            DELETE
            FROM file_assets
            WHERE account_id=#{accountId}
            """)
    void deleteAssets(@Param("accountId") String accountId);

    // 移除组织成员关系，关联的 workspace_grants 通过外键级联清理。
    @Delete("""
            DELETE
            FROM organization_members
            WHERE account_id=#{accountId}
            """)
    void deleteOrganizationMemberships(@Param("accountId") String accountId);

    // 匿名化保留原账号 ID 供历史记录引用，同时替换原用户名和凭据并标记注销。
    @Update("""
            UPDATE accounts
            SET username=#{username}, display_name='已注销用户', student_no=NULL, password_hash=#{passwordHash},
                appearance_index=NULL, appearance_version=0, status='deleted'
            WHERE id=#{accountId}
            """)
    void anonymizeAccount(@Param("username") String username, @Param("passwordHash") String passwordHash, @Param("accountId") String accountId);
}
