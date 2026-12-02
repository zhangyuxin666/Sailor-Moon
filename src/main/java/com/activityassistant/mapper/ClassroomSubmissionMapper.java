// 处理作业提交和附件关联 SQL。

package com.activityassistant.mapper;

import com.activityassistant.entity.SubmissionFile;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Optional;

@Mapper
public interface ClassroomSubmissionMapper {
    @Select("""
            SELECT storage_key, original_filename, content_type
            FROM file_assets
            WHERE todo_id = #{todoId} AND account_id = #{accountId}
            ORDER BY created_at DESC
            LIMIT 1
            """)
    SubmissionFile findLatestFileRow(
            @Param("todoId") String todoId, @Param("accountId") String accountId);

    default Optional<SubmissionFile> findLatestFile(
            String todoId, String accountId) {
        return Optional.ofNullable(findLatestFileRow(todoId, accountId));
    }
}
