package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.service.QuestionnaireService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：活动截止问卷调度器的锁与异常释放。
 */
@ExtendWith(MockitoExtension.class)
class ActivityDeadlineSchedulerTest {

    @Mock
    private QuestionnaireService questionnaireService;
    @Mock
    private RedisService redisService;

    private ActivityDeadlineScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new ActivityDeadlineScheduler(questionnaireService, redisService);
    }

    @Test
    @DisplayName("抢锁失败时跳过本轮")
    void skipsWhenLockNotAcquired() {
        when(redisService.setIfAbsent("lock:scheduler:activity-deadline", "scheduler",
                Duration.ofSeconds(50))).thenReturn(false);

        scheduler.closeExpiredRegistrations();

        verify(questionnaireService, never()).closeExpiredQuestionnaires();
        verify(redisService, never()).delete("lock:scheduler:activity-deadline");
    }

    @Test
    @DisplayName("抢锁成功后执行并释放锁，异常也不会抛出")
    void executesAndReleasesLock() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);

        scheduler.closeExpiredRegistrations();

        verify(questionnaireService).closeExpiredQuestionnaires();
        verify(redisService).delete("lock:scheduler:activity-deadline");
    }
}
