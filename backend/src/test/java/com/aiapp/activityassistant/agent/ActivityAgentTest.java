package com.aiapp.activityassistant.agent;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.dto.ActivityGenerateDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ActivityEventLog;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.mapper.ActivityEventLogMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：ActivityAgent 的草稿生成编排、状态保护、失败回滚与复盘。
 */
@ExtendWith(MockitoExtension.class)
class ActivityAgentTest {

    @Mock
    private ActivityService activityService;
    @Mock
    private Planner planner;
    @Mock
    private QuestionnaireMapper questionnaireMapper;
    @Mock
    private QuestionnaireResponseMapper responseMapper;
    @Mock
    private ActivityEventLogMapper eventLogMapper;
    @Mock
    private ObjectMapper draftMapper;

    private ActivityAgent agent;

    @BeforeEach
    void setUp() {
        agent = new ActivityAgent(activityService, planner, questionnaireMapper, responseMapper,
                eventLogMapper, draftMapper);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("生成草稿成功：写入草稿内容、进入待确认并清理缓存")
    void generateDraftSuccessUpdatesActivity() throws Exception {
        Activity initial = activity(1L, 1L, 1);
        Activity latest = activity(1L, 1L, 1);
        when(activityService.getById(1L)).thenReturn(initial, latest);

        PlannerResult plan = new PlannerResult();
        plan.setPlanContent("活动策划");
        plan.setIntroduction("活动介绍");
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);
        when(planner.plan(initial, options)).thenReturn(plan);
        when(draftMapper.writeValueAsString(any())).thenReturn("{\"planContent\":\"活动策划\"}");

        agent.generateDraft(1L, options);

        assertEquals("活动策划", latest.getPlanContent());
        assertEquals("{\"planContent\":\"活动策划\"}", latest.getDraftContent());
        assertEquals(1, latest.getDraftStatus());
        assertEquals(5, latest.getStatus());
        verify(activityService).updateById(latest);
        verify(activityService).evictDetailCache(1L);
        assertNull(UserContext.getCurrentUserIdOrNull());
    }

    @Test
    @DisplayName("活动不存在时直接结束，不调用 AI")
    void generateDraftMissingActivityReturnsEarly() {
        when(activityService.getById(1L)).thenReturn(null);

        agent.generateDraft(1L, new ActivityGenerateDTO());

        verifyNoInteractions(planner);
        verify(activityService, never()).updateById(any());
    }

    @Test
    @DisplayName("活动状态不是策划中时跳过 AI 生成")
    void generateDraftSkipsWhenStatusChanged() {
        Activity activity = activity(1L, 1L, 4);
        when(activityService.getById(1L)).thenReturn(activity);

        agent.generateDraft(1L, new ActivityGenerateDTO());

        verifyNoInteractions(planner);
        verifyNoInteractions(draftMapper);
        verify(activityService, never()).updateById(any());
    }

    @Test
    @DisplayName("AI 生成失败时回滚为草稿并清理缓存")
    void generateDraftFailureRollsBackToDraft() {
        Activity activity = activity(1L, 1L, 1);
        when(activityService.getById(1L)).thenReturn(activity);
        when(planner.plan(any(), any())).thenThrow(new RuntimeException("AI unavailable"));

        agent.generateDraft(1L, new ActivityGenerateDTO());

        assertEquals(0, activity.getStatus());
        assertEquals(0, activity.getDraftStatus());
        verify(activityService).updateById(activity);
        verify(activityService).evictDetailCache(1L);
        assertNull(UserContext.getCurrentUserIdOrNull());
    }

    @Test
    @DisplayName("复盘会汇总反馈与事件记录并写回活动")
    void reviewCollectsFeedbackAndEventLogs() {
        Activity activity = activity(1L, 1L, 2);
        when(activityService.getById(1L)).thenReturn(activity);

        Questionnaire feedback = new Questionnaire();
        feedback.setId(5L);
        when(questionnaireMapper.selectOne(any())).thenReturn(feedback);
        List<QuestionnaireResponse> responses = List.of(new QuestionnaireResponse());
        List<ActivityEventLog> logs = List.of(new ActivityEventLog());
        when(responseMapper.selectList(any())).thenReturn(responses);
        when(eventLogMapper.selectList(any())).thenReturn(logs);
        when(planner.review(eq(activity), anyList(), anyList())).thenReturn("复盘总结");

        String review = agent.review(1L);

        assertEquals("复盘总结", review);
        assertEquals("复盘总结", activity.getReviewContent());
        assertEquals(3, activity.getStatus());
        verify(activityService).updateById(activity);
        verify(activityService).evictDetailCache(1L);
        verify(planner).review(activity, responses, logs);
    }

    @Test
    @DisplayName("复盘时活动不存在返回 null")
    void reviewMissingActivityReturnsNull() {
        when(activityService.getById(1L)).thenReturn(null);

        assertNull(agent.review(1L));

        verifyNoInteractions(planner, questionnaireMapper, responseMapper, eventLogMapper);
    }

    private Activity activity(Long id, Long creatorId, int status) {
        Activity activity = new Activity();
        activity.setId(id);
        activity.setCreatorId(creatorId);
        activity.setStatus(status);
        activity.setTitle("测试活动");
        return activity;
    }
}
