package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;

/**
 * 定时任务基类：用模板方法把「抢锁 - 执行 - 释放锁」这段横切逻辑收口到一处。
 *
 * 子类只需要回答两个问题：抢哪把锁（{@link #lockKey()}）、做什么事（{@link #doExecute()}）。
 * 统一在此处理三件事：
 * 1. 多实例互斥：Redis 的 setIfAbsent 保证同一时刻只有一个实例执行；
 * 2. 异常隔离：单轮失败只记日志，不抛出，避免影响后续调度轮次；
 * 3. 锁释放：无论成功失败都在 finally 中删除，TTL 仅作为进程崩溃时的兜底。
 *
 * 锁 TTL 取 50 秒：小于 60 秒的调度间隔，保证下一轮触发前锁一定已释放；
 * 又足够覆盖单轮扫描的耗时。
 */
@Slf4j
public abstract class AbstractLockedJob implements ScheduledJob {

    /** 调度锁有效期：必须小于 cron 间隔（60 秒），否则下一轮会被自己的锁挡住 */
    private static final Duration LOCK_TTL = Duration.ofSeconds(50);
    private static final String LOCK_VALUE = "scheduler";

    protected final RedisService redisService;

    protected AbstractLockedJob(RedisService redisService) {
        this.redisService = redisService;
    }

    /**
     * 模板方法：抢锁成功后执行子类业务，并在 finally 中释放锁。
     * 用 final 修饰，防止子类绕过加锁与异常处理。
     */
    @Override
    public final void execute() {
        String key = lockKey();
        if (!redisService.setIfAbsent(key, LOCK_VALUE, LOCK_TTL)) {
            log.debug("[{}] 其他实例/上一轮正在执行，本轮跳过", name());
            return;
        }
        long start = System.currentTimeMillis();
        try {
            doExecute();
        } catch (Exception e) {
            log.error("[{}] 执行异常", name(), e);
        } finally {
            redisService.delete(key);
            log.debug("[{}] 执行完成，耗时 {} ms", name(), System.currentTimeMillis() - start);
        }
    }

    /**
     * 本任务使用的 Redis 锁 key，命名规范：lock:scheduler:{任务名}。
     */
    protected abstract String lockKey();

    /**
     * 真正的业务逻辑，由子类实现。
     */
    protected abstract void doExecute();

    /**
     * 默认从锁 key 中截取任务名，子类可覆盖。
     */
    @Override
    public String name() {
        return lockKey().replace("lock:scheduler:", "");
    }
}
