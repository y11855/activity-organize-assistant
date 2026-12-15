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
 * 单元测试：任务截止调度器的锁与异常释放。
 */
@ExtendWith(MockitoExtension.class)
class TaskDeadlineSchedulerTest {

    @Mock
    private TaskService taskService;
    @Mock
    private RedisService redisService;

    private TaskDeadlineScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new TaskDeadlineScheduler(taskService, redisService);
    }

    @Test
    @DisplayName("抢锁失败时跳过本轮")
    void skipsWhenLockNotAcquired() {
        when(redisService.setIfAbsent("lock:scheduler:task-deadline", "scheduler",
                Duration.ofSeconds(50))).thenReturn(false);

        scheduler.remindUpcomingTasks();

        verify(taskService, never()).remindUpcomingDeadlines();
        verify(redisService, never()).delete("lock:scheduler:task-deadline");
    }

    @Test
    @DisplayName("抢锁成功后执行并释放锁，异常被吞掉")
    void executesAndReleasesLockEvenOnFailure() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        doThrow(new RuntimeException("db down")).when(taskService).remindUpcomingDeadlines();

        scheduler.remindUpcomingTasks();

        verify(taskService).remindUpcomingDeadlines();
        verify(redisService).delete("lock:scheduler:task-deadline");
    }
}
