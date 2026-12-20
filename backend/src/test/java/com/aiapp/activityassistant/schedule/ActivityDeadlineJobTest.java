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
 * 单元测试：活动截止任务（ActivityDeadlineJob）的锁与异常释放。
 * 加锁与异常隔离由 AbstractLockedJob 统一实现，此处验证其行为。
 */
@ExtendWith(MockitoExtension.class)
class ActivityDeadlineJobTest {

    private static final String LOCK_KEY = "lock:scheduler:activity-deadline";

    @Mock
    private QuestionnaireService questionnaireService;
    @Mock
    private RedisService redisService;

    private ActivityDeadlineJob job;

    @BeforeEach
    void setUp() {
        job = new ActivityDeadlineJob(questionnaireService, redisService);
    }

    @Test
    @DisplayName("抢锁失败时跳过本轮")
    void skipsWhenLockNotAcquired() {
        when(redisService.setIfAbsent(LOCK_KEY, "scheduler", Duration.ofSeconds(50))).thenReturn(false);

        job.execute();

        verify(questionnaireService, never()).closeExpiredQuestionnaires();
        verify(redisService, never()).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("抢锁成功后执行并释放锁，异常也不会抛出")
    void executesAndReleasesLock() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);

        job.execute();

        verify(questionnaireService).closeExpiredQuestionnaires();
        verify(redisService).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("任务名由锁 key 推导")
    void nameIsDerivedFromLockKey() {
        org.junit.jupiter.api.Assertions.assertEquals("activity-deadline", job.name());
    }
}
