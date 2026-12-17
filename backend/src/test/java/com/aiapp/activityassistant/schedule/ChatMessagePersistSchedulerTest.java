package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.service.ChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：聊天消息批量落库调度器的锁与异常释放。
 */
@ExtendWith(MockitoExtension.class)
class ChatMessagePersistSchedulerTest {

    private static final String LOCK_KEY = "lock:scheduler:chat-message-persist";

    @Mock
    private ChatService chatService;
    @Mock
    private RedisService redisService;

    private ChatMessagePersistScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new ChatMessagePersistScheduler(chatService, redisService);
    }

    @Test
    @DisplayName("抢锁失败时跳过本轮且不释放锁")
    void skipsWhenLockNotAcquired() {
        when(redisService.setIfAbsent(LOCK_KEY, "scheduler", Duration.ofSeconds(30))).thenReturn(false);

        scheduler.persistPendingMessages();

        verify(chatService, never()).flushPendingMessages();
        verify(redisService, never()).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("抢锁成功后执行批量落库并释放锁")
    void executesAndReleasesLock() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(chatService.flushPendingMessages()).thenReturn(3);

        scheduler.persistPendingMessages();

        verify(chatService).flushPendingMessages();
        verify(redisService).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("批量落库异常被吞掉且仍然释放锁")
    void releasesLockWhenFlushFails() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        doThrow(new RuntimeException("db down")).when(chatService).flushPendingMessages();

        assertDoesNotThrow(() -> scheduler.persistPendingMessages());

        verify(redisService).delete(LOCK_KEY);
    }
}
