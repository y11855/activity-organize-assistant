package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.vo.DashboardOverviewVO;

/**
 * 业务接口：数据大屏领域的能力定义（数据范围限定为传入账号本人）。
 *
 * <p>概览数据按用户维度缓存，实时动态写入 Redis 后立即失效缓存，
 * 因此大屏既能承受轮询压力，又能在事件发生后近实时刷新。</p>
 */
public interface DashboardService {

    /**
     * 大屏概览：Redis 缓存 60 秒，消息队列事件会主动失效。
     */
    DashboardOverviewVO overview(Long userId);

    /**
     * 记录实时动态并失效大屏缓存（由 Kafka 消费者调用；Kafka 不可用时发布方兜底调用）。
     */
    void recordEvent(Long ownerId, String type, String content);
}
