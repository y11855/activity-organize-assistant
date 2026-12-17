package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.QuestionnaireService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：活动结束反馈通知调度器的锁、跳过条件与通知发送。
 */
@ExtendWith(MockitoExtension.class)
class FeedbackNotifySchedulerTest {

    private static final String LOCK_KEY = "lock:scheduler:feedback-notify";

    @Mock
    private ActivityService activityService;
    @Mock
    private QuestionnaireService questionnaireService;
    @Mock
    private QuestionnaireMapper questionnaireMapper;
    @Mock
    private QuestionnaireResponseMapper responseMapper;
    @Mock
    private MessageService messageService;
    @Mock
    private RedisService redisService;

    private FeedbackNotifyScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new FeedbackNotifyScheduler(activityService, questionnaireService,
                questionnaireMapper, responseMapper, messageService, redisService);
    }

    @Test
    @DisplayName("抢不到调度锁时直接返回")
    void skipsWhenLockNotAcquired() {
        when(redisService.setIfAbsent(LOCK_KEY, "scheduler", Duration.ofSeconds(50)))
                .thenReturn(false);

        scheduler.scanAndNotify();

        verifyNoInteractions(activityService, messageService);
        verify(redisService, never()).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("没有到期的进行中活动时不更新任何活动")
    void noDueActivitiesDoesNothing() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of());

        scheduler.scanAndNotify();

        verify(activityService, never()).updateById(any(Activity.class));
        verify(redisService).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("活动没有报名问卷时标记已通知并跳过")
    void activityWithoutRegistrationQuestionnaireIsMarkedNotified() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        Activity activity = activity();
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(activity));
        when(questionnaireMapper.selectOne(any())).thenReturn(null);

        scheduler.scanAndNotify();

        assertEquals(1, activity.getFeedbackNotified());
        assertEquals(3, activity.getStatus());
        verify(activityService).updateById(activity);
        verifyNoInteractions(responseMapper, questionnaireService, messageService);
        verify(redisService).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("活动没有有效报名者时只标记已通知")
    void activityWithoutResponsesIsMarkedNotified() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        Activity activity = activity();
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(activity));
        Questionnaire regQ = new Questionnaire();
        regQ.setId(5L);
        when(questionnaireMapper.selectOne(any())).thenReturn(regQ);
        when(responseMapper.selectList(any())).thenReturn(List.of());

        scheduler.scanAndNotify();

        assertEquals(1, activity.getFeedbackNotified());
        assertEquals(3, activity.getStatus());
        verifyNoInteractions(questionnaireService, messageService);
        verify(activityService).updateById(activity);
    }

    @Test
    @DisplayName("有报名者时确保反馈问卷并按人去重发送通知")
    void notifiesDistinctRespondents() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        Activity activity = activity();
        activity.setTitle("元旦晚会");
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(activity));
        Questionnaire regQ = new Questionnaire();
        regQ.setId(5L);
        when(questionnaireMapper.selectOne(any())).thenReturn(regQ);
        QuestionnaireResponse first = response(2L);
        QuestionnaireResponse duplicate = response(2L);
        QuestionnaireResponse second = response(3L);
        QuestionnaireResponse anonymous = response(null);
        when(responseMapper.selectList(any())).thenReturn(List.of(first, duplicate, second, anonymous));
        when(questionnaireService.ensureFeedbackQuestionnaire(10L)).thenReturn(9L);

        scheduler.scanAndNotify();

        verify(messageService).send(eq(2L), eq("【活动反馈】元旦晚会"),
                contains("/questionnaires/9/fill"), eq(10L), eq(MessageType.ACTIVITY_FEEDBACK));
        verify(messageService).send(eq(3L), eq("【活动反馈】元旦晚会"),
                contains("/questionnaires/9/fill"), eq(10L), eq(MessageType.ACTIVITY_FEEDBACK));
        verify(messageService, never()).send(isNull(), anyString(), anyString(), eq(10L),
                any(MessageType.class));
        assertEquals(1, activity.getFeedbackNotified());
        assertEquals(3, activity.getStatus());
        verify(activityService).updateById(activity);
        verify(redisService).delete(LOCK_KEY);
    }

    @Test
    @DisplayName("单个用户发送失败不影响其他人")
    void oneMessageFailureDoesNotBlockOthers() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        Activity activity = activity();
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(activity));
        Questionnaire regQ = new Questionnaire();
        regQ.setId(5L);
        when(questionnaireMapper.selectOne(any())).thenReturn(regQ);
        when(responseMapper.selectList(any())).thenReturn(List.of(response(2L), response(3L)));
        when(questionnaireService.ensureFeedbackQuestionnaire(10L)).thenReturn(9L);
        doThrow(new RuntimeException("send failed")).when(messageService)
                .send(eq(2L), anyString(), anyString(), eq(10L), any(MessageType.class));

        scheduler.scanAndNotify();

        verify(messageService).send(eq(3L), anyString(), anyString(), eq(10L),
                any(MessageType.class));
        assertEquals(1, activity.getFeedbackNotified());
        assertEquals(3, activity.getStatus());
    }

    @Test
    @DisplayName("扫描异常时仍释放调度锁")
    void lockIsReleasedWhenScanFails() {
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenThrow(new RuntimeException("db down"));

        scheduler.scanAndNotify();

        verify(redisService).delete(LOCK_KEY);
    }

    private Activity activity() {
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTitle("元旦晚会");
        activity.setStatus(2);
        activity.setFeedbackNotified(0);
        return activity;
    }

    private QuestionnaireResponse response(Long respondentId) {
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setRespondentId(respondentId);
        response.setStatus(1);
        return response;
    }
}
