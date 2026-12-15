package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.mq.UserBehaviorPublisher;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.QuestionnaireSaveDTO;
import com.aiapp.activityassistant.dto.ResponseSubmitDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.QuestionnaireLike;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.QuestionnaireLikeMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.mapper.UserRecommendationMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：问卷发布/编辑/点赞/报名提交等核心分支。
 */
@ExtendWith(MockitoExtension.class)
class QuestionnaireServiceImplTest {

    private static final Long CURRENT_USER_ID = 1L;

    @Mock
    private ActivityService activityService;
    @Mock
    private QuestionnaireResponseMapper responseMapper;
    @Mock
    private QuestionnaireLikeMapper likeMapper;
    @Mock
    private UserRecommendationMapper recommendationMapper;
    @Mock
    private UserService userService;
    @Mock
    private ActivityEventPublisher eventPublisher;
    @Mock
    private UserBehaviorPublisher behaviorPublisher;
    @Mock
    private QuestionnaireMapper questionnaireMapper;

    private QuestionnaireServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new QuestionnaireServiceImpl(activityService, responseMapper, likeMapper,
                recommendationMapper, userService, eventPublisher, behaviorPublisher);
        ReflectionTestUtils.setField(service, "baseMapper", questionnaireMapper);
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of("leader"),
                List.of("questionnaire:view", "questionnaire:manage"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("发布问卷会校验管理权限并把状态改为已发布")
    void publishUpdatesStatusAndChecksManage() {
        Questionnaire q = questionnaire(1L, 10L, 0);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);

        service.publish(1L);

        verify(activityService).checkManage(10L, "questionnaire:manage");
        ArgumentCaptor<Questionnaire> captor = ArgumentCaptor.forClass(Questionnaire.class);
        verify(questionnaireMapper).updateById(captor.capture());
        assertEquals(1, captor.getValue().getStatus());
    }

    @Test
    @DisplayName("问卷不存在时发布直接跳过")
    void publishMissingQuestionnaireDoesNothing() {
        when(questionnaireMapper.selectById(99L)).thenReturn(null);

        service.publish(99L);

        verifyNoInteractions(activityService);
        verify(questionnaireMapper, never()).updateById(any(Questionnaire.class));
    }

    @Test
    @DisplayName("编辑不存在的问卷抛 NOT_FOUND")
    void updateMissingQuestionnaireThrowsNotFound() {
        when(questionnaireMapper.selectById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.update(99L, new QuestionnaireSaveDTO()));

        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
        verifyNoInteractions(activityService);
    }

    @Test
    @DisplayName("编辑时题目为空会保留原题目")
    void updatePreservesQuestionsWhenNull() {
        Questionnaire q = questionnaire(1L, 10L, 0);
        q.setQuestions("old-questions");
        when(questionnaireMapper.selectById(1L)).thenReturn(q);

        QuestionnaireSaveDTO dto = new QuestionnaireSaveDTO();
        dto.setTitle("新标题");
        dto.setDescription("新描述");
        dto.setCoverImage("/cover.png");
        dto.setQuestions(null);

        service.update(1L, dto);

        verify(activityService).checkManage(10L, "questionnaire:manage");
        ArgumentCaptor<Questionnaire> captor = ArgumentCaptor.forClass(Questionnaire.class);
        verify(questionnaireMapper).updateById(captor.capture());
        Questionnaire updated = captor.getValue();
        assertEquals("新标题", updated.getTitle());
        assertEquals("新描述", updated.getDescription());
        assertEquals("/cover.png", updated.getCoverImage());
        assertEquals("old-questions", updated.getQuestions());
    }

    @Test
    @DisplayName("重复点赞视为幂等，不再插入记录")
    void likeWhenAlreadyLikedIsIdempotent() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(likeMapper.selectCount(any())).thenReturn(1L);

        service.like(1L);

        verify(likeMapper, never()).insert(any(QuestionnaireLike.class));
        verifyNoInteractions(behaviorPublisher);
    }

    @Test
    @DisplayName("首次点赞会插入记录并上报行为")
    void likeInsertsAndPublishesBehavior() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTag("sports");
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(likeMapper.selectCount(any())).thenReturn(0L);
        when(activityService.getById(10L)).thenReturn(activity);

        service.like(1L);

        verify(likeMapper).insert(any(QuestionnaireLike.class));
        verify(behaviorPublisher).publish(CURRENT_USER_ID, 1L, 10L, "sports",
                UserBehaviorPublisher.TYPE_LIKE, 0);
    }

    @Test
    @DisplayName("未发布问卷拒绝提交答卷")
    void submitResponseRejectsUnpublishedQuestionnaire() {
        Questionnaire q = questionnaire(1L, 10L, 0);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.submitResponse(1L, new ResponseSubmitDTO()));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
        verifyNoInteractions(responseMapper);
    }

    @Test
    @DisplayName("首次提交答卷会插入记录并发布报名事件")
    void submitResponseInsertsAndPublishesEvent() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        q.setType(2);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);

        User user = new User();
        user.setId(CURRENT_USER_ID);
        user.setNickname("张三");
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user);
        when(responseMapper.selectOne(any())).thenReturn(null);

        Activity activity = new Activity();
        activity.setId(10L);
        activity.setCreatorId(1L);
        activity.setTitle("元旦晚会");
        when(activityService.getById(10L)).thenReturn(activity);

        ResponseSubmitDTO dto = new ResponseSubmitDTO();
        dto.setAnswer("{\"q1\":\"A\"}");

        service.submitResponse(1L, dto);

        ArgumentCaptor<QuestionnaireResponse> captor = ArgumentCaptor.forClass(QuestionnaireResponse.class);
        verify(responseMapper).insert(captor.capture());
        QuestionnaireResponse saved = captor.getValue();
        assertEquals(CURRENT_USER_ID, saved.getRespondentId());
        assertEquals("张三", saved.getRespondentName());
        assertEquals("{\"q1\":\"A\"}", saved.getAnswer());
        assertEquals(1, saved.getStatus());
        verify(eventPublisher).publish(eq(ActivityEventType.REGISTRATION_SUBMITTED),
                eq(1L), eq(10L), eq("张三 报名了「元旦晚会」"));
    }

    @Test
    @DisplayName("自动截止只关闭活动已结束的已发布报名问卷")
    void closeExpiredQuestionnairesClosesEndedOnes() {
        Questionnaire ended = questionnaire(1L, 10L, 1);
        Questionnaire running = questionnaire(2L, 11L, 1);
        when(questionnaireMapper.selectList(any())).thenReturn(List.of(ended, running));

        Activity endedActivity = new Activity();
        endedActivity.setId(10L);
        endedActivity.setEndTime(LocalDateTime.now().minusMinutes(1));
        Activity runningActivity = new Activity();
        runningActivity.setId(11L);
        runningActivity.setEndTime(LocalDateTime.now().plusDays(1));
        when(activityService.listByIds(any())).thenReturn(List.of(endedActivity, runningActivity));

        int closed = service.closeExpiredQuestionnaires();

        assertEquals(1, closed);
        verify(questionnaireMapper).updateById(argThat((Questionnaire q) ->
                q.getId().equals(1L) && q.getStatus() == 2));
        verify(questionnaireMapper, never()).updateById(argThat((Questionnaire q) ->
                q.getId().equals(2L)));
    }

    private Questionnaire questionnaire(Long id, Long activityId, int status) {
        Questionnaire q = new Questionnaire();
        q.setId(id);
        q.setActivityId(activityId);
        q.setType(1);
        q.setTitle("测试问卷");
        q.setStatus(status);
        return q;
    }
}
