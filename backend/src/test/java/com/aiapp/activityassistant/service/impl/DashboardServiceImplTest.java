package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.mapper.MessageMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.mapper.ReminderMapper;
import com.aiapp.activityassistant.mapper.TaskAssignmentMapper;
import com.aiapp.activityassistant.vo.DashboardOverviewVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：数据大屏概览缓存、聚合统计与实时动态。
 */
@ExtendWith(MockitoExtension.class)
class DashboardServiceImplTest {

    @Mock
    private ActivityMapper activityMapper;
    @Mock
    private QuestionnaireResponseMapper responseMapper;
    @Mock
    private TaskAssignmentMapper taskMapper;
    @Mock
    private ReminderMapper reminderMapper;
    @Mock
    private MessageMapper messageMapper;
    @Mock
    private RedisService redisService;

    private DashboardServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new DashboardServiceImpl(activityMapper, responseMapper, taskMapper,
                reminderMapper, messageMapper, redisService);
    }

    @Test
    @DisplayName("概览缓存命中时直接返回，不查询数据库")
    void overviewReturnsCachedValue() {
        DashboardOverviewVO cached = new DashboardOverviewVO();
        when(redisService.get("dashboard:overview:1")).thenReturn(cached);

        DashboardOverviewVO result = service.overview(1L);

        assertSame(cached, result);
        verifyNoInteractions(activityMapper, responseMapper, taskMapper, reminderMapper, messageMapper);
    }

    @Test
    @DisplayName("概览未命中时聚合活动、报名、任务、提醒与消息数据并回填缓存")
    void overviewBuildsAggregatedData() {
        when(redisService.get("dashboard:overview:1")).thenReturn(null);
        when(activityMapper.selectList(any())).thenReturn(List.of(
                activity(0), activity(2), activity(3)));
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setActivityId(1L);
        response.setStatus(1);
        response.setSubmitTime(LocalDateTime.now());
        when(responseMapper.selectList(any())).thenReturn(List.of(response));

        TaskAssignment done = new TaskAssignment();
        done.setStatus(2);
        TaskAssignment todo = new TaskAssignment();
        todo.setStatus(0);
        when(taskMapper.selectList(any())).thenReturn(List.of(done, todo));
        when(taskMapper.selectCount(any())).thenReturn(1L);
        when(reminderMapper.selectCount(any())).thenReturn(2L);
        when(messageMapper.selectCount(any())).thenReturn(3L);
        when(redisService.range("dashboard:feed:1", 0, 19)).thenReturn(List.of(
                Map.of("type", "报名", "content", "张三报名了", "time", "12-15 10:00:00")));

        DashboardOverviewVO result = service.overview(1L);

        assertEquals(3L, result.getActivityTotal());
        assertEquals(1L, result.getRunningCount());
        assertEquals(1L, result.getCompletedCount());
        assertEquals(1L, result.getPendingCount());
        assertEquals(0L, result.getCancelledCount());
        assertEquals(1L, result.getRegistrationTotal());
        assertEquals(2L, result.getTaskTotal());
        assertEquals(1L, result.getTaskCompleted());
        assertEquals(50, result.getTaskCompletionRate());
        assertEquals(1L, result.getMyTodoCount());
        assertEquals(2L, result.getReminderCount());
        assertEquals(3L, result.getUnreadMessages());
        assertEquals(6, result.getStatusDistribution().size());
        assertEquals(7, result.getRegistrationTrend().size());
        assertEquals(1, result.getRecentEvents().size());
        assertEquals("报名", result.getRecentEvents().get(0).getType());
        // 概览缓存 TTL 带 ±10% 抖动（防雪崩），这里只校验写入并带过期时间
        verify(redisService).set(eq("dashboard:overview:1"), eq(result), any(Duration.class));
    }

    @Test
    @DisplayName("记录实时动态会裁剪 Feed 并失效概览缓存")
    void recordEventPushesFeedAndEvictsCache() {
        service.recordEvent(1L, "报名", "张三报名了");

        verify(redisService).pushCapped(eq("dashboard:feed:1"), any(Map.class), eq(20));
        verify(redisService).delete("dashboard:overview:1");
    }

    private Activity activity(int status) {
        Activity activity = new Activity();
        activity.setId((long) status + 1);
        activity.setStatus(status);
        return activity;
    }
}
