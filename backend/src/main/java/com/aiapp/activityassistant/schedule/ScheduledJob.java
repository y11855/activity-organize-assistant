package com.aiapp.activityassistant.schedule;

/**
 * 定时任务（Job）抽象：一个 Job 只描述「做什么」，不关心「什么时候做」。
 *
 * 职责划分与 Quartz 的模型一致：
 * - Job        ：任务逻辑，即本接口的实现类；
 * - Trigger    ：触发规则，见 {@link SchedulerTrigger} 上的 cron 表达式；
 * - Dispatcher ：调度与并发控制，见 {@link AbstractLockedJob} 的模板方法与 Redis 锁。
 *
 * 之所以不直接引入 Quartz：本项目的任务都是固定频率扫描，没有任务依赖、
 * 日历排除和动态增删的需求，用 Spring Task 即可，避免引入多余的调度中心。
 */
public interface ScheduledJob {

    /**
     * 任务名，用于日志与监控，例如 activity-deadline。
     */
    String name();

    /**
     * 执行一次任务。实现类只写业务，加锁与异常隔离由基类统一处理。
     */
    void execute();
}
