package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.service.ChatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * 定时任务（Spring Scheduling）：聊天消息批量落库。
 *
 * 发送消息时只写 Redis（最近消息缓存 + 待入库缓冲），本任务每 5 秒把缓冲中的消息
 * 批量写入 chat_message 表；多实例部署时用 Redis 锁保证同一时刻只有一个实例执行，
 * 没有待入库消息时不产生任何数据库访问。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatMessagePersistScheduler {

    private static final String LOCK_KEY = "lock:scheduler:chat-message-persist";
    private static final Duration LOCK_TTL = Duration.ofSeconds(30);

    private final ChatService chatService;
    private final RedisService redisService;

    /**
     * 抢到锁的实例消费待入库缓冲并批量写库。
     *
     * 单轮异常只记录日志，不影响下一轮调度；任务结束主动释放锁，避免空等过期。
     */
    // 每 5 秒执行一次
    @Scheduled(fixedDelay = 5000)
    public void persistPendingMessages() {
        boolean locked = redisService.setIfAbsent(LOCK_KEY, "scheduler", LOCK_TTL);
        if (!locked) {
            return;
        }
        try {
            int saved = chatService.flushPendingMessages();
            if (saved > 0) {
                log.info("[聊天] 批量入库 {} 条消息", saved);
            }
        } catch (Exception e) {
            log.error("[聊天] 待入库消息批量写入失败", e);
        } finally {
            redisService.delete(LOCK_KEY);
        }
    }
}
