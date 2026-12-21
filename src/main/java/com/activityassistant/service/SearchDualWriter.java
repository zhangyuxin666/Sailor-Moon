package com.activityassistant.service;

import com.activityassistant.config.SearchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 应用层双写器 —— 在 PostgreSQL 事务提交成功后，立即把最新数据同步到 Elasticsearch。
 *
 * 【整体定位】
 * PostgreSQL 是权威数据源（写入入口、事务保证），Elasticsearch 是查询加速副本。
 * 本类实现"应用层双写"的快路径：事务提交后立刻直写 ES，用户马上能搜到。
 * 如果直写失败（ES 挂了），runSafely() 会吞掉异常，由 outbox 表 + SearchSyncRelay 定时重试做最终一致。
 *
 * 【调用时机】
 * 业务 Service（如 ActivityService）在同一个事务内写完 PG 后，调用本类的 afterCommit 方法。
 * 本类会检测当前是否在事务中：
 *   - 在事务中 → 注册 TransactionSynchronization.afterCommit() 回调，等事务提交后再执行
 *   - 不在事务中 → 直接执行（调用方保证数据已持久化）
 */
@Service
public class SearchDualWriter {

    /** SLF4J 日志：直写 ES 失败时记录 warn 级别日志，便于排查。 */
    private static final Logger log = LoggerFactory.getLogger(SearchDualWriter.class);

    /** 真正干活的索引服务：把 PG 业务数据翻译成 ES 文档并写入。 */
    private final SearchIndexService index;

    /** 搜索相关配置：提供 dualWriteEnabled() 开关，可在 ES 故障时整体关闭双写。 */
    private final SearchProperties properties;

    /**
     * 构造器注入（Spring 推荐的方式，保证依赖不可变）。
     *
     * @param index      索引同步服务
     * @param properties 搜索配置
     */
    public SearchDualWriter(SearchIndexService index, SearchProperties properties) {
        this.index = index;
        this.properties = properties;
    }

    // ==================== 公开入口：调用者只管传 ID，不关心事务状态 ====================

    /**
     * 知识库文档更新后，事务提交成功再同步到 ES。
     * <p>
     * 调用时机：ActivityService 在 INSERT/UPDATE 完 rag_documents 表后，
     * 同一个事务内调用此方法注册 afterCommit 回调。
     *
     * @param documentId 知识库文档 ID（对应 rag_documents.id）
     */
    public void knowledgeAfterCommit(String documentId) {
        // 把"同步知识库"这个动作包装成 Lambda，交给 afterCommit() 决定何时执行
        afterCommit(() -> index.syncKnowledge(documentId));
    }

    /**
     * 活动更新后，事务提交成功再同步到 ES。
     *
     * @param activityId 活动 ID（对应 activities.id）
     */
    public void activityAfterCommit(String activityId) {
        afterCommit(() -> index.syncActivity(activityId));
    }

    // ==================== 核心机制：事务感知的回调注册 ====================

    /**
     * 保证 action 只在 PostgreSQL 事务提交成功后才执行。
     * <p>
     * 为什么要这样做？
     * 如果直接在业务事务内调用 ES 写入，此时 PG 事务还没提交：
     *   - ES 写入的数据可能和 PG 不一致（脏读）
     *   - 如果后续业务逻辑抛异常回滚了事务，ES 里却已经有了数据
     * 所以必须等事务 commit 后再执行 ES 写入。
     *
     * @param action 事务提交后要执行的动作（通常是 lambda 表达式）
     */
    private void afterCommit(Runnable action) {
        // ① 配置开关：双写整体关闭时直接跳过（ES 故障兜底）
        if (!properties.dualWriteEnabled()) return;

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            // ② 在事务内：注册 Spring 事务同步回调
            //    Spring 会在当前事务 commit 后自动触发 afterCommit()
            TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        runSafely(action);   // 安全执行，吞掉 ES 异常
                    }
                }
            );
        } else {
            // ③ 不在事务内：调用方保证数据已持久化，直接执行
            runSafely(action);
        }
    }

    // ==================== 异常兜底：ES 挂了不能拖垮主业务 ====================

    /**
     * 安全执行 ES 写入动作。
     * <p>
     * 设计原则：可观测性/加速组件（ES）挂了，绝对不能让主业务（PG 事务）的返回受影响。
     * 因为用户数据已经成功写入 PG，如果 ES 同步失败让用户收到 500，那就是"明明存好了却报错"。
     *
     * 兜底方案：outbox 表（search_sync_outbox）里已经留了一条 pending 状态的事件，
     * SearchSyncRelay 会定时扫描并重试，保证最终一致性。
     *
     * @param action 要执行的 ES 写入动作
     */
    private void runSafely(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException exception) {
            // 直写 ES 失败 → 记 warn 日志，不抛异常 → 不影响主业务返回
            // outbox 中继器（SearchSyncRelay）会在后台定时重试同一个聚合对象
            log.warn("Direct Elasticsearch dual write failed; the outbox will retry: {}", exception.getMessage());
        }
    }
}