// 查询班级群聊权限及消息，支持按班级分配消息序号和按客户端标识去重。

package com.activityassistant.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface ClassChatMapper {
    // 【班级权限】班级成员或拥有该班所属组织管理权限的账号可以进入群聊。（握手通过：心跳检测；发送通过：发送去重）
    String CAN_ENTER = """
            (EXISTS (SELECT 1 FROM class_members cm WHERE cm.class_id = c.id AND cm.account_id = #{accountId})
             OR (#{manager} AND EXISTS (SELECT 1 FROM class_organizations co
                 JOIN organization_members om ON om.organization_id = co.organization_id
                 WHERE co.class_id = c.id AND om.account_id = #{accountId} AND om.role IN ('owner', 'manager'))))
            """;
    // 普通消息标识不允许冒号。正式通知及长消息的续段由服务端写入，不根据正文判断身份。
    String MESSAGES = """
            SELECT m.sequence, m.sender_id, a.display_name AS sender_name, m.body, m.created_at,
                   (m.client_message_id LIKE 'notice:%' OR m.client_message_id LIKE 'more:%') AS is_notice,
                   CASE WHEN m.client_message_id LIKE 'todo:%' THEN split_part(m.client_message_id, ':', 2) END AS todo_id
            FROM class_chat_messages m JOIN accounts a ON a.id = m.sender_id WHERE m.class_id = #{classId}
            """;

    @Select("SELECT c.id, c.name FROM classes c WHERE " + CAN_ENTER + " ORDER BY c.name, c.id")
    List<Map<String, Object>> rooms(@Param("accountId") String accountId, @Param("manager") boolean manager);

    @Select("SELECT EXISTS (SELECT 1 FROM classes c WHERE c.id = #{classId} AND " + CAN_ENTER + ")")
    boolean canEnter(@Param("classId") String classId, @Param("accountId") String accountId, @Param("manager") boolean manager);

    // 【增量查询】只取序号大于 after 的消息，升序返回，每批最多 100 条。（下一步：消息去重）
    @Select(MESSAGES + " AND m.sequence > #{after} ORDER BY m.sequence LIMIT 100")
    List<Map<String, Object>> after(@Param("classId") String classId, @Param("after") long after);

    // 【历史分页】latest 查最近一页，before 查指定序号之前的一页，均按降序取最多 30 条。（下一步：消息反转）
    @Select(MESSAGES + " ORDER BY m.sequence DESC LIMIT 30")
    List<Map<String, Object>> latest(@Param("classId") String classId);

    @Select(MESSAGES + " AND m.sequence < #{before} ORDER BY m.sequence DESC LIMIT 30")
    List<Map<String, Object>> before(@Param("classId") String classId, @Param("before") long before);

    @Select("SELECT id FROM classes WHERE id = #{classId} FOR UPDATE")
    String lockClass(@Param("classId") String classId);

    @Select(MESSAGES + " AND m.sender_id = #{senderId} AND m.client_message_id = #{clientId}")
    Map<String, Object> byClientId(@Param("classId") String classId, @Param("senderId") String senderId,
                                   @Param("clientId") String clientId);

    @Select("SELECT COALESCE(MAX(sequence), 0) + 1 FROM class_chat_messages WHERE class_id = #{classId}")
    long nextSequence(@Param("classId") String classId);

    // 群聊消息表由 Flyway 的 V18 迁移创建。
    // 【消息入库】MyBatis 将参数绑定到 INSERT 语句，把消息写入 PostgreSQL。（事务提交后：跨节点监听）
    @Insert("""
            INSERT INTO class_chat_messages (class_id, sequence, sender_id, client_message_id, body, created_at)
            VALUES (#{classId}, #{sequence}, #{senderId}, #{clientId}, #{body}, #{createdAt})
            """)
    void insertMessage(@Param("classId") String classId, @Param("sequence") long sequence,
                       @Param("senderId") String senderId, @Param("clientId") String clientId,
                       @Param("body") String body, @Param("createdAt") String createdAt);

    @Select(MESSAGES + " AND m.sequence = #{sequence}")
    Map<String, Object> bySequence(@Param("classId") String classId, @Param("sequence") long sequence);
}
