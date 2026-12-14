package com.activityassistant.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/** Read models and outbox operations used by Elasticsearch synchronization. */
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
                       SELECT ac.organization_id FROM activity_classes ac
                       WHERE ac.activity_id=a.id LIMIT 1
                   ),'') AS organization_id
            FROM activities a
            WHERE CAST(#{activityId} AS text) IS NULL OR a.id=CAST(#{activityId} AS text)
            ORDER BY a.created_at,a.id
            """)
    List<Map<String, Object>> listActivityRows(@Param("activityId") String activityId);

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
