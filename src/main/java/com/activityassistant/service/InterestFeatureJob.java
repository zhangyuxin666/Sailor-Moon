package com.activityassistant.service;

import com.activityassistant.mapper.BehaviorMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 用户画像对账任务。
 *
 * <p>请求内的 {@link ActivityBehaviorService#record} 是增量累加，网络重试、
 * Kafka 消费失败或人工修数都可能让 user_interest_features 和 behavior_events
 * 不一致。本任务每 60 秒挑出最近 10 分钟有行为事件的账号，用近 30 天原始事件
 * 整份重算并覆盖画像，保证"画像 = 明细的可重放聚合"。
 *
 * <p>定时器用 Spring 自带的 {@code @Scheduled}（项目已开启 {@code @EnableScheduling}），
 * 多实例部署时用 PostgreSQL 事务级 advisory lock 互斥，锁随事务提交/回滚自动释放。
 */
@Component
public class InterestFeatureJob {
    private static final Logger log = LoggerFactory.getLogger(InterestFeatureJob.class);
    private final BehaviorMapper mapper;

    public InterestFeatureJob(BehaviorMapper mapper) {
        this.mapper = mapper;
    }

    // 定时重算待更新的用户兴趣特征，供推荐业务读取。
    @Scheduled(fixedDelayString = "${app.behavior.recompute-interval-ms:60000}",
            initialDelayString = "${app.behavior.recompute-initial-delay-ms:30000}")
    @Transactional(rollbackFor = Exception.class)
    public void recomputeRecentlyActive() {
        if (!mapper.tryRecomputeLock()) return;   // 另一个实例正在算，本轮直接跳过
        List<String> accounts = mapper.recentlyActiveAccounts();
        for (String accountId : accounts) {
            mapper.resetFeatures(accountId);
            for (Map<String, Object> row : mapper.recomputeFeatures(accountId)) {
                mapper.overwriteFeatures(accountId,
                        String.valueOf(row.get("category")),
                        ((Number) row.get("views")).intValue(),
                        ((Number) row.get("dwell_ms")).intValue(),
                        ((Number) row.get("share_clicks")).intValue(),
                        ((Number) row.get("score")).intValue());
            }
        }
        if (!accounts.isEmpty()) log.info("interest features recomputed for {} accounts", accounts.size());
    }
}
