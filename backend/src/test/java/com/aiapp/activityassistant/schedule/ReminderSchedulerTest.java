package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.service.ReminderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：提醒调度器的锁与异常释放。
 */
@ExtendWith(MockitoExtension.class)
class ReminderSchedulerTest {

    @Mock
    private ReminderService reminderService;
    @Mock
    private RedisService redisService;

    private ReminderScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new ReminderScheduler(reminderService, redisService);
    }

    @Test
    @DisplayName("抢锁失败时跳过本轮")
    void skipsWhenLockNotAcquired() {
        when(redisService.setIfAbsent("lock:scheduler:reminder", "scheduler",
                Duration.ofSeconds(50))).thenReturn(false);

        scheduler.scanReminders();

        verify(reminderService, never()).triggerDueReminders();
        verify(redisService, never()).delete("lock:scheduler:reminder");
    }

    @Test
    @DisplayName("抢锁成功后执行并释放锁，异常被吞掉")
    void executesAndReleasesLockEvenOnFailure() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        doThrow(new RuntimeException("db down")).when(reminderService).triggerDueReminders();

        scheduler.scanReminders();

        verify(reminderService).triggerDueReminders();
        verify(redisService).delete("lock:scheduler:reminder");
    }
}
