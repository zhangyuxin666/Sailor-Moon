// 处理作业提交和附件关联 SQL。

package com.activityassistant.mapper;

import com.activityassistant.entity.SubmissionFile;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Optional;

@Mapper
public interface ClassroomSubmissionMapper {
    @Select("SELECT * FROM file_assets WHERE id=#{id} FOR UPDATE")
    java.util.Map<String, Object> lockAsset(@Param("id") String id);

    @org.apache.ibatis.annotations.Update("UPDATE file_assets SET todo_id=#{todoId} WHERE id=#{id}")
    void attach(@Param("id") String id, @Param("todoId") String todoId);
    @Select("""
            SELECT f.storage_key, f.original_filename, f.content_type
            FROM file_assets f
            JOIN todo_assignees a ON a.file_path=f.id AND a.todo_id=f.todo_id AND a.account_id=f.account_id
            WHERE f.todo_id = #{todoId} AND f.account_id = #{accountId}
            ORDER BY f.created_at DESC
            LIMIT 1
            """)
    SubmissionFile findLatestFileRow(
            @Param("todoId") String todoId, @Param("accountId") String accountId);

    default Optional<SubmissionFile> findLatestFile(
            String todoId, String accountId) {
        return Optional.ofNullable(findLatestFileRow(todoId, accountId));
    }
}
