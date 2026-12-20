package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.service.TaskService;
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
 * 单元测试：任务截止提醒任务（TaskDeadlineJob）的锁与异常释放。
 */
@ExtendWith(MockitoExtension.class)
class TaskDeadlineJobTest {

    private static final String LOCK_KEY = "lock:scheduler:task-deadline";

    @Mock
    private TaskService taskService;
    @Mock
    private RedisService redisService;

    private TaskDeadlineJob job;

    @BeforeEach
    void setUp() {
        job = new TaskDeadlineJob(taskService, redisService);
    }

    @Test
    @DisplayName("抢锁失败时跳过本轮")
    void skipsWhenLockNotAcquired() {
        when(redisService.setIfAbsent(LOCK_KEY, "scheduler", Duration.ofSeconds(50))).thenReturn(false);

        job.execute();

        verify(taskService, never()).remindUpcomingDeadlines();
        verify(redisService, never()).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("抢锁成功后执行并释放锁，异常被吞掉")
    void executesAndReleasesLockEvenOnFailure() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        doThrow(new RuntimeException("db down")).when(taskService).remindUpcomingDeadlines();

        job.execute();

        verify(taskService).remindUpcomingDeadlines();
        verify(redisService).delete(LOCK_KEY);
    }
}
