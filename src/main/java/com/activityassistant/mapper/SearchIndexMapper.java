package com.activityassistant.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/// 读取模型和 Elasticsearch 同步使用的发件箱（outbox）操作。
@Mapper
public interface SearchIndexMapper {
    @Select("""
            WITH searchable AS (
                SELECT c.id::text AS record_id,c.document_id::text AS parent_id,
                       d.organization_id::text AS organization_id,d.source,c.content,
                       c.chunk_index,c.embedding::text AS embedding,d.version,d.updated_at
                FROM rag_document_chunks c
                JOIN rag_documents d ON d.id=c.document_id
                WHERE c.document_version=d.version
                UNION ALL
                SELECT d.id::text,d.id::text,d.organization_id::text,d.source,d.content,
                       -1,d.embedding::text,d.version,d.updated_at
                FROM rag_documents d
                WHERE NOT EXISTS (
                    SELECT 1 FROM rag_document_chunks c
                    WHERE c.document_id=d.id AND c.document_version=d.version
                )
            )
            SELECT record_id,parent_id,organization_id,source,content,chunk_index,embedding,version,updated_at
            FROM searchable
            WHERE CAST(#{documentId} AS text) IS NULL OR parent_id=CAST(#{documentId} AS text)
            ORDER BY parent_id,chunk_index
            """)
    List<Map<String, Object>> listKnowledgeRows(@Param("documentId") String documentId);

    @Select("""
            SELECT a.id,a.user_id,a.title,COALESCE(a.raw_input,'') AS raw_input,
                   COALESCE(a.plan_json,'') AS plan_json,a.status,a.created_at,a.version,
                   COALESCE((
                       SELECT owner.id::text FROM accounts owner
                       WHERE owner.username=a.user_id LIMIT 1
                   ),'') AS owner_account_id,
                   COALESCE((
                       SELECT string_agg(DISTINCT ac.class_id::text, ',')
                       FROM activity_classes ac WHERE ac.activity_id=a.id
                   ),'') AS class_ids,
                   COALESCE((
                       SELECT ac.organization_id FROM activity_classes ac
                       WHERE ac.activity_id=a.id LIMIT 1
                   ),'') AS organization_id
            FROM activities a
            WHERE CAST(#{activityId} AS text) IS NULL OR a.id=CAST(#{activityId} AS text)
            ORDER BY a.created_at,a.id
            """)
    List<Map<String, Object>> listActivityRows(@Param("activityId") String activityId);

    @Select("""
            SELECT c.id,c.name,c.manager_id,c.created_at,
                   COALESCE(co.organization_id,'') AS organization_id
            FROM classes c
            LEFT JOIN class_organizations co ON co.class_id=c.id
            WHERE CAST(#{classId} AS text) IS NULL OR c.id=CAST(#{classId} AS text)
            ORDER BY c.created_at,c.id
            """)
    List<Map<String, Object>> listClassRows(@Param("classId") String classId);

    @Select("""
            SELECT t.id,t.activity_id,t.title,COALESCE(t.description,'') AS description,
                   t.assignee,t.status,t.deadline,t.priority,t.version,t.created_at,
                   COALESCE(a.title,'') AS activity_title,
                   COALESCE((
                       SELECT ac.organization_id FROM activity_classes ac
                       WHERE ac.activity_id=t.activity_id LIMIT 1
                   ),'') AS organization_id,
                   COALESCE((
                       SELECT string_agg(DISTINCT ata.account_id::text, ',')
                       FROM activity_task_assignees ata WHERE ata.task_id=t.id
                   ),'') AS assignee_ids
            FROM tasks t
            LEFT JOIN activities a ON a.id=t.activity_id
            WHERE CAST(#{taskId} AS text) IS NULL OR t.id=CAST(#{taskId} AS text)
            ORDER BY t.created_at,t.id
            """)
    List<Map<String, Object>> listTaskRows(@Param("taskId") String taskId);

    @Select("""
            SELECT t.id,t.class_id,t.title,COALESCE(t.description,'') AS description,
                   t.kind,t.deadline,t.status,t.created_at,
                   COALESCE(c.name,'') AS class_name,
                   COALESCE(co.organization_id,'') AS organization_id,
                   COALESCE((
                       SELECT string_agg(DISTINCT ta.account_id::text, ',')
                       FROM todo_assignees ta WHERE ta.todo_id=t.id
                   ),'') AS assignee_ids
            FROM todos t
            LEFT JOIN classes c ON c.id=t.class_id
            LEFT JOIN class_organizations co ON co.class_id=t.class_id
            WHERE CAST(#{todoId} AS text) IS NULL OR t.id=CAST(#{todoId} AS text)
            ORDER BY t.created_at,t.id
            """)
    List<Map<String, Object>> listTodoRows(@Param("todoId") String todoId);

    @Select("""
            SELECT id,name,description,organization_id,creator_id,version,created_at,updated_at
            FROM business_templates
            WHERE CAST(#{templateId} AS text) IS NULL OR id=CAST(#{templateId} AS text)
            ORDER BY updated_at,id
            """)
    List<Map<String, Object>> listTemplateRows(@Param("templateId") String templateId);

    @Select("""
            SELECT class_id::text
            FROM class_members
            WHERE account_id=#{accountId}
            ORDER BY class_id
            """)
    List<String> listMemberClassIds(@Param("accountId") String accountId);

    @Select("SELECT pg_try_advisory_xact_lock(90317241)")
    boolean trySearchIndexLock();

    @Select("""
            SELECT id,aggregate_type,aggregate_id,operation,attempts
            FROM search_sync_outbox
            WHERE status='pending' AND available_at<=clock_timestamp()
            ORDER BY id
            LIMIT #{limit}
            """)
    List<Map<String, Object>> pendingEvents(@Param("limit") int limit);

    @Update("""
            UPDATE search_sync_outbox
            SET status='processing',attempts=attempts+1
            WHERE id=#{id} AND status='pending'
            """)
    int claimEvent(@Param("id") long id);

    @Update("""
            UPDATE search_sync_outbox
            SET status='done',processed_at=clock_timestamp(),error=NULL
            WHERE id=#{id}
            """)
    int completeEvent(@Param("id") long id);

    @Update("""
            UPDATE search_sync_outbox
            SET status=CASE WHEN attempts>=5 THEN 'failed' ELSE 'pending' END,
                available_at=clock_timestamp()+make_interval(secs=>LEAST(60,attempts*attempts)),
                error=#{error}
            WHERE id=#{id}
            """)
    int failEvent(@Param("id") long id, @Param("error") String error);
}
