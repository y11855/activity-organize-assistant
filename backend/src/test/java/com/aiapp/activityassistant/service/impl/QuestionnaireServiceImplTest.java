package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.mq.UserBehaviorPublisher;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.BehaviorReportDTO;
import com.aiapp.activityassistant.dto.QuestionnaireSaveDTO;
import com.aiapp.activityassistant.dto.ResponseSubmitDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.QuestionnaireLike;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.entity.UserRecommendation;
import com.aiapp.activityassistant.mapper.QuestionnaireLikeMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.mapper.UserRecommendationMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.OptionCountVO;
import com.aiapp.activityassistant.vo.QuestionStatVO;
import com.aiapp.activityassistant.vo.QuestionnaireResponseVO;
import com.aiapp.activityassistant.vo.QuestionnaireVO;
import com.aiapp.activityassistant.vo.ResponseStatisticsVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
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
                recommendationMapper, userService, eventPublisher, behaviorPublisher, new ObjectMapper());
        ReflectionTestUtils.setField(service, "baseMapper", questionnaireMapper);
        for (Class<?> entity : List.of(Activity.class, Questionnaire.class, QuestionnaireLike.class,
                QuestionnaireResponse.class, UserRecommendation.class)) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
        }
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
        // 创建人设为他人：本用例验证提交逻辑，不能撞上「创建人禁填自己问卷」的校验
        activity.setCreatorId(99L);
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
                eq(99L), eq(10L), eq("张三 报名了「元旦晚会」"));
    }

    @Test
    @DisplayName("重复提交答卷会更新原记录并保留已报名状态")
    void submitResponseUpdatesExistingResponse() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        q.setType(2);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        User user = new User();
        user.setId(CURRENT_USER_ID);
        user.setNickname("张三");
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user);
        QuestionnaireResponse existing = new QuestionnaireResponse();
        existing.setQuestionnaireId(1L);
        existing.setRespondentId(CURRENT_USER_ID);
        existing.setAnswer("old");
        existing.setStatus(2);
        when(responseMapper.selectOne(any())).thenReturn(existing);
        Activity activity = new Activity();
        activity.setId(10L);
        // 创建人设为他人：本用例验证提交逻辑，不能撞上「创建人禁填自己问卷」的校验
        activity.setCreatorId(99L);
        activity.setTitle("元旦晚会");
        when(activityService.getById(10L)).thenReturn(activity);
        ResponseSubmitDTO dto = new ResponseSubmitDTO();
        dto.setAnswer("new");

        service.submitResponse(1L, dto);

        verify(responseMapper).updateById(existing);
        verify(responseMapper, never()).insert(any(QuestionnaireResponse.class));
        assertEquals(1, existing.getStatus());
        assertEquals("new", existing.getAnswer());
        assertEquals("张三", existing.getRespondentName());
        verify(eventPublisher).publish(eq(ActivityEventType.REGISTRATION_SUBMITTED),
                eq(99L), eq(10L), eq("张三 报名了「元旦晚会」"));
    }

    @Test
    @DisplayName("活动已结束后报名问卷拒绝提交")
    void submitResponseRejectsEndedActivity() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        q.setType(1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setEndTime(LocalDateTime.now().minusMinutes(1));
        when(activityService.getById(10L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.submitResponse(1L, new ResponseSubmitDTO()));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
        verifyNoInteractions(userService, responseMapper);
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

    @Test
    @DisplayName("生成报名问卷：已存在直接复用，不存在则创建默认问卷")
    void generateReusesOrCreatesQuestionnaire() {
        Questionnaire existing = questionnaire(5L, 10L, 1);
        when(questionnaireMapper.selectOne(any(), eq(true))).thenReturn(existing, (Questionnaire) null);
        doAnswer(invocation -> {
            Questionnaire created = invocation.getArgument(0);
            created.setId(9L);
            return 1;
        }).when(questionnaireMapper).insert(any(Questionnaire.class));

        assertEquals(5L, service.generate(10L));
        assertEquals(9L, service.generate(10L));

        verify(activityService, org.mockito.Mockito.times(2))
                .checkManage(10L, "questionnaire:manage");
        ArgumentCaptor<Questionnaire> captor = ArgumentCaptor.forClass(Questionnaire.class);
        verify(questionnaireMapper).insert(captor.capture());
        assertEquals(10L, captor.getValue().getActivityId());
        assertEquals(1, captor.getValue().getStatus());
        assertTrue(captor.getValue().getQuestions().contains("是否参加"));
    }

    @Test
    @DisplayName("截止问卷会校验管理权限并改为已截止")
    void closeUpdatesStatus() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);

        service.close(1L);

        verify(activityService).checkManage(10L, "questionnaire:manage");
        assertEquals(2, q.getStatus());
        verify(questionnaireMapper).updateById(q);
    }

    @Test
    @DisplayName("按活动查询问卷会校验访问权限并映射 VO")
    void listByActivityMapsQuestionnaires() {
        when(questionnaireMapper.selectList(any())).thenReturn(List.of(questionnaire(1L, 10L, 1)));

        List<QuestionnaireVO> list = service.listByActivity(10L);

        verify(activityService).checkAccess(10L);
        assertEquals(1, list.size());
        assertEquals("测试问卷", list.get(0).getTitle());
    }

    @Test
    @DisplayName("详情会补全活动信息、点赞数与报名状态")
    void detailEnrichesActivityAndUserState() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTitle("元旦晚会");
        activity.setTag("sports");
        activity.setIntroduction("活动介绍");
        activity.setStartTime(LocalDateTime.now().plusDays(1));
        activity.setEndTime(LocalDateTime.now().plusDays(1).plusHours(2));
        activity.setLocation("操场");
        when(activityService.getById(10L)).thenReturn(activity);
        QuestionnaireLike like = new QuestionnaireLike();
        like.setQuestionnaireId(1L);
        like.setUserId(2L);
        when(likeMapper.selectList(any())).thenReturn(List.of(like), List.of(like));
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setQuestionnaireId(1L);
        response.setRespondentId(CURRENT_USER_ID);
        response.setStatus(1);
        when(responseMapper.selectList(any())).thenReturn(List.of(response));

        QuestionnaireVO vo = service.detail(1L);

        assertEquals("元旦晚会", vo.getActivityTitle());
        assertEquals("运动", vo.getActivityTagName());
        assertEquals("活动介绍", vo.getIntroduction());
        assertEquals("操场", vo.getLocation());
        assertEquals(1, vo.getLikeCount());
        assertTrue(vo.getLiked());
        assertTrue(vo.getRegistered());
    }

    @Test
    @DisplayName("报名明细会按状态过滤并映射字段")
    void listResponsesMapsFields() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setId(3L);
        response.setQuestionnaireId(1L);
        response.setRespondentId(2L);
        response.setRespondentName("张三");
        response.setAnswer("{\"q1\":\"A\"}");
        response.setStatus(1);
        response.setSubmitTime(LocalDateTime.now());
        when(responseMapper.selectList(any())).thenReturn(List.of(response));

        List<QuestionnaireResponseVO> list = service.listResponses(1L, 1);

        verify(activityService).checkManage(10L, "questionnaire:manage");
        assertEquals(1, list.size());
        assertEquals("张三", list.get(0).getRespondentName());
        assertEquals(1, list.get(0).getStatus());
    }

    @Test
    @DisplayName("统计按状态分组，并按日期升序生成时间线")
    void statisticsAggregatesResponses() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        LocalDateTime today = LocalDateTime.now();
        QuestionnaireResponse first = new QuestionnaireResponse();
        first.setStatus(1);
        first.setSubmitTime(today);
        QuestionnaireResponse second = new QuestionnaireResponse();
        second.setStatus(2);
        second.setSubmitTime(today);
        QuestionnaireResponse third = new QuestionnaireResponse();
        third.setStatus(null);
        third.setSubmitTime(today.minusDays(1));
        when(responseMapper.selectList(any())).thenReturn(List.of(first, second, third));

        ResponseStatisticsVO vo = service.statistics(1L);

        assertEquals(3L, vo.getTotal().longValue());
        assertEquals(2L, vo.getByStatus().get(1).longValue());
        assertEquals(1L, vo.getByStatus().get(2).longValue());
        assertEquals(2, vo.getTimeline().size());
        assertEquals(today.minusDays(1).toLocalDate().toString(), vo.getTimeline().get(0).get("date"));
    }

    @Test
    @DisplayName("反馈问卷已存在时恢复发布，不存在时创建默认模板")
    void ensureFeedbackQuestionnaireCreatesOrReopens() {
        Questionnaire existing = questionnaire(5L, 10L, 0);
        existing.setType(2);
        when(questionnaireMapper.selectOne(any(), eq(true))).thenReturn(existing, (Questionnaire) null);
        doAnswer(invocation -> {
            Questionnaire created = invocation.getArgument(0);
            created.setId(9L);
            return 1;
        }).when(questionnaireMapper).insert(any(Questionnaire.class));

        assertEquals(5L, service.ensureFeedbackQuestionnaire(10L));
        assertEquals(1, existing.getStatus());
        verify(questionnaireMapper).updateById(existing);
        assertEquals(9L, service.ensureFeedbackQuestionnaire(10L));
        ArgumentCaptor<Questionnaire> captor = ArgumentCaptor.forClass(Questionnaire.class);
        verify(questionnaireMapper).insert(captor.capture());
        assertEquals(2, captor.getValue().getType());
        assertEquals(1, captor.getValue().getStatus());
        assertEquals("活动反馈问卷", captor.getValue().getTitle());
    }

    @Test
    @DisplayName("我的问卷分页汇总创建人活动、报名人数与点赞状态")
    void listMineEnrichesPage() {
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setCreatorId(CURRENT_USER_ID);
        activity.setTitle("元旦晚会");
        activity.setTag("sports");
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(activity));
        Page<Questionnaire> page = new Page<>(1, 10);
        page.setRecords(List.of(questionnaire(1L, 10L, 1)));
        page.setTotal(1);
        when(questionnaireMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(activityService.listByIds(any())).thenReturn(List.of(activity));
        QuestionnaireLike like = new QuestionnaireLike();
        like.setQuestionnaireId(1L);
        like.setUserId(CURRENT_USER_ID);
        when(likeMapper.selectList(any())).thenReturn(List.of(like), List.of(like));
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setQuestionnaireId(1L);
        response.setRespondentId(CURRENT_USER_ID);
        response.setStatus(1);
        when(responseMapper.selectList(any())).thenReturn(List.of(response), List.of(response));

        PageVO<QuestionnaireVO> result = service.listMine(new PageQuery(), 1);

        assertEquals(1L, result.getTotal().longValue());
        QuestionnaireVO vo = result.getRecords().get(0);
        assertEquals("元旦晚会", vo.getActivityTitle());
        assertEquals("运动", vo.getActivityTagName());
        assertEquals(1, vo.getResponseCount());
        assertEquals(1, vo.getLikeCount());
        assertTrue(vo.getLiked());
        assertTrue(vo.getRegistered());
    }

    @Test
    @DisplayName("我发布的问卷按类型筛选反馈问卷")
    void listMineFiltersByType() {
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setCreatorId(CURRENT_USER_ID);
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(activity));
        Page<Questionnaire> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(questionnaireMapper.selectPage(any(Page.class), any())).thenReturn(page);

        service.listMine(new PageQuery(), 2);

        ArgumentCaptor<com.baomidou.mybatisplus.core.conditions.Wrapper> captor =
                ArgumentCaptor.forClass(com.baomidou.mybatisplus.core.conditions.Wrapper.class);
        verify(questionnaireMapper).selectPage(any(Page.class), captor.capture());
        assertTrue(captor.getValue().getSqlSegment().contains("type"));
    }

    @Test
    @DisplayName("取消点赞直接删除当前用户点赞记录")
    void unlikeDeletesLike() {
        service.unlike(1L);

        verify(likeMapper).delete(any());
    }

    @Test
    @DisplayName("行为上报只接受 view/like，未知类型静默忽略")
    void reportBehaviorPublishesOnlySupportedType() {
        BehaviorReportDTO valid = new BehaviorReportDTO();
        valid.setQuestionnaireId(1L);
        valid.setType(UserBehaviorPublisher.TYPE_VIEW);
        valid.setDurationSeconds(30);
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTag("sports");
        when(activityService.getById(10L)).thenReturn(activity);

        service.reportBehavior(valid);

        verify(behaviorPublisher).publish(CURRENT_USER_ID, 1L, 10L, "sports",
                UserBehaviorPublisher.TYPE_VIEW, 30);

        BehaviorReportDTO invalid = new BehaviorReportDTO();
        invalid.setQuestionnaireId(1L);
        invalid.setType("unknown");
        service.reportBehavior(invalid);
        verify(behaviorPublisher, org.mockito.Mockito.times(1))
                .publish(eq(CURRENT_USER_ID), eq(1L), eq(10L), eq("sports"),
                        eq(UserBehaviorPublisher.TYPE_VIEW), eq(30));
    }

    @Test
    @DisplayName("已发布问卷分页使用列表数据并补全报名人数")
    void listPublishedEnrichesPage() {
        Page<Questionnaire> page = new Page<>(1, 10);
        page.setRecords(List.of(questionnaire(1L, 10L, 1)));
        page.setTotal(1);
        when(questionnaireMapper.selectPage(any(Page.class), any())).thenReturn(page);
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTitle("元旦晚会");
        activity.setTag("sports");
        when(activityService.listByIds(any())).thenReturn(List.of(activity));
        when(likeMapper.selectList(any())).thenReturn(List.of());
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setQuestionnaireId(1L);
        response.setRespondentId(CURRENT_USER_ID);
        response.setStatus(1);
        when(responseMapper.selectList(any())).thenReturn(List.of(response));

        PageVO<QuestionnaireVO> result = service.listPublished(new PageQuery());

        assertEquals(1L, result.getTotal().longValue());
        assertEquals(1, result.getRecords().get(0).getResponseCount());
        assertEquals("元旦晚会", result.getRecords().get(0).getActivityTitle());
    }

    @Test
    @DisplayName("我报名的问卷只保留报名类型并按报名时间顺序分页")
    void listRegisteredFiltersRegistrationQuestionnaires() {
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setQuestionnaireId(1L);
        response.setRespondentId(CURRENT_USER_ID);
        response.setStatus(1);
        when(responseMapper.selectList(any())).thenReturn(List.of(response));
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectBatchIds(any())).thenReturn(List.of(q));
        when(activityService.listByIds(any())).thenReturn(List.of());
        when(likeMapper.selectList(any())).thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listRegistered(new PageQuery(), 1);

        assertEquals(1L, result.getTotal().longValue());
        assertEquals(1L, result.getRecords().get(0).getId().longValue());
        assertTrue(result.getRecords().get(0).getRegistered());
    }

    @Test
    @DisplayName("筛选反馈问卷时返回已填写的反馈问卷")
    void listRegisteredReturnsFeedbackQuestionnaires() {
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setQuestionnaireId(2L);
        response.setRespondentId(CURRENT_USER_ID);
        response.setStatus(1);
        when(responseMapper.selectList(any())).thenReturn(List.of(response));
        Questionnaire feedback = questionnaire(2L, 10L, 1);
        feedback.setType(2);
        when(questionnaireMapper.selectBatchIds(any())).thenReturn(List.of(feedback));
        when(activityService.listByIds(any())).thenReturn(List.of());
        when(likeMapper.selectList(any())).thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listRegistered(new PageQuery(), 2);

        assertEquals(1L, result.getTotal().longValue());
        assertEquals(2L, result.getRecords().get(0).getId().longValue());
        assertEquals(2, result.getRecords().get(0).getType());
        assertTrue(result.getRecords().get(0).getRegistered());
    }

    @Test
    @DisplayName("我点赞的问卷按点赞记录加载并标记已点赞")
    void listLikedMapsLikedState() {
        QuestionnaireLike like = new QuestionnaireLike();
        like.setQuestionnaireId(1L);
        like.setUserId(CURRENT_USER_ID);
        when(likeMapper.selectList(any())).thenReturn(List.of(like));
        when(questionnaireMapper.selectBatchIds(any()))
                .thenReturn(List.of(questionnaire(1L, 10L, 1)));
        when(activityService.listByIds(any())).thenReturn(List.of());
        when(responseMapper.selectList(any())).thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listLiked(new PageQuery());

        assertEquals(1L, result.getTotal().longValue());
        assertTrue(result.getRecords().get(0).getLiked());
    }

    @Test
    @DisplayName("兴趣推荐按标签匹配活动并排除已报名问卷")
    void listRecommendedUsesInterestTags() {
        UserRecommendation interest = new UserRecommendation();
        interest.setUserId(CURRENT_USER_ID);
        interest.setTag("sports");
        when(recommendationMapper.selectList(any())).thenReturn(List.of(interest));
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setCreatorId(2L);
        activity.setTag("sports");
        activity.setTitle("荧光夜跑");
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(activity));
        when(questionnaireMapper.selectList(any()))
                .thenReturn(List.of(questionnaire(1L, 10L, 1)));
        when(activityService.listByIds(any())).thenReturn(List.of(activity));
        when(likeMapper.selectList(any())).thenReturn(List.of());
        when(responseMapper.selectList(any())).thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listRecommended(new PageQuery());

        assertEquals(1L, result.getTotal().longValue());
        assertEquals("荧光夜跑", result.getRecords().get(0).getActivityTitle());
    }

    @Test
    @DisplayName("冷启动无兴趣标签时推荐直接返回空")
    void listRecommendedColdStartReturnsEmpty() {
        when(recommendationMapper.selectList(any())).thenReturn(List.of());
        when(responseMapper.selectList(any())).thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listRecommended(new PageQuery());

        assertEquals(0L, result.getTotal().longValue());
        assertTrue(result.getRecords().isEmpty());
    }

    @Test
    @DisplayName("报名明细可以导出为 Excel 字节流")
    void exportResponsesReturnsExcelBytes() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setRespondentName("张三");
        response.setStatus(1);
        response.setAnswer("{\"q1\":\"A\"}");
        response.setSubmitTime(LocalDateTime.now());
        when(responseMapper.selectList(any())).thenReturn(List.of(response));

        byte[] bytes = service.exportResponses(1L);

        assertTrue(bytes.length > 0);
        verify(activityService).checkManage(10L, "questionnaire:manage");
    }

    @Test
    @DisplayName("编辑问卷时传入题目会覆盖原题目")
    void updateReplacesQuestionsWhenProvided() {
        Questionnaire q = questionnaire(1L, 10L, 0);
        q.setQuestions("old");
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        QuestionnaireSaveDTO dto = new QuestionnaireSaveDTO();
        dto.setQuestions("new");

        service.update(1L, dto);

        assertEquals("new", q.getQuestions());
        verify(questionnaireMapper).updateById(q);
    }

    @Test
    @DisplayName("我创建的问卷在没有活动时直接返回空页")
    void listMineWithoutActivitiesReturnsEmptyPage() {
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listMine(new PageQuery(), 1);

        assertEquals(0L, result.getTotal().longValue());
        assertTrue(result.getRecords().isEmpty());
    }

    @Test
    @DisplayName("问卷不存在时详情、提交、明细、统计、导出和点赞都返回 NOT_FOUND")
    void missingQuestionnaireIsRejectedByAllLookups() {
        when(questionnaireMapper.selectById(99L)).thenReturn(null);

        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.detail(99L)).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.submitResponse(99L, new ResponseSubmitDTO())).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.listResponses(99L, null)).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.statistics(99L)).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.exportResponses(99L)).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.like(99L)).getCode());
    }

    @Test
    @DisplayName("没有已发布报名问卷时自动截止直接返回 0")
    void closeExpiredWithoutPublishedQuestionnairesReturnsZero() {
        when(questionnaireMapper.selectList(any())).thenReturn(List.of());

        assertEquals(0, service.closeExpiredQuestionnaires());
        verifyNoInteractions(activityService);
    }

    @Test
    @DisplayName("并发重复点赞由唯一键兜底，不再上报行为")
    void duplicateLikeInsertIsTolerated() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(likeMapper.selectCount(any())).thenReturn(0L);
        when(likeMapper.insert(any(QuestionnaireLike.class))).thenThrow(new DuplicateKeyException("dup"));

        service.like(1L);

        verify(likeMapper).insert(any(QuestionnaireLike.class));
        verifyNoInteractions(behaviorPublisher);
    }

    @Test
    @DisplayName("当前用户没有报名记录时我报名的列表为空")
    void listRegisteredWithoutResponsesReturnsEmptyPage() {
        when(responseMapper.selectList(any())).thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listRegistered(new PageQuery(), 1);

        assertEquals(0L, result.getTotal().longValue());
        assertTrue(result.getRecords().isEmpty());
        verifyNoInteractions(questionnaireMapper);
    }

    @Test
    @DisplayName("兴趣标签没有匹配到活动时推荐返回空")
    void listRecommendedWithoutMatchingActivitiesReturnsEmpty() {
        UserRecommendation interest = new UserRecommendation();
        interest.setUserId(CURRENT_USER_ID);
        interest.setTag("sports");
        when(recommendationMapper.selectList(any())).thenReturn(List.of(interest));
        when(responseMapper.selectList(any())).thenReturn(List.of());
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listRecommended(new PageQuery());

        assertEquals(0L, result.getTotal().longValue());
        assertTrue(result.getRecords().isEmpty());
    }

    @Test
    @DisplayName("我点赞的列表没有点赞记录时返回空页")
    void listLikedWithoutLikesReturnsEmptyPage() {
        when(likeMapper.selectList(any())).thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listLiked(new PageQuery());

        assertEquals(0L, result.getTotal().longValue());
        assertTrue(result.getRecords().isEmpty());
        verifyNoInteractions(questionnaireMapper);
    }

    @Test
    @DisplayName("已发布列表没有数据时不会继续批量统计")
    void listPublishedEmptyPageSkipsEnrichment() {
        Page<Questionnaire> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(questionnaireMapper.selectPage(any(Page.class), any())).thenReturn(page);

        PageVO<QuestionnaireVO> result = service.listPublished(new PageQuery());

        assertEquals(0L, result.getTotal().longValue());
        assertTrue(result.getRecords().isEmpty());
        verifyNoInteractions(activityService);
    }

    @Test
    @DisplayName("行为上报找不到问卷时静默丢弃")
    void reportBehaviorIgnoresMissingQuestionnaire() {
        when(questionnaireMapper.selectById(99L)).thenReturn(null);
        BehaviorReportDTO dto = new BehaviorReportDTO();
        dto.setType("view");
        dto.setQuestionnaireId(99L);

        service.reportBehavior(dto);

        verifyNoInteractions(behaviorPublisher);
    }

    @Test
    @DisplayName("兴趣推荐按标签优先级排序多个候选问卷")
    void listRecommendedSortsCandidatesByTagRank() {
        UserRecommendation sports = new UserRecommendation();
        sports.setUserId(CURRENT_USER_ID);
        sports.setTag("sports");
        UserRecommendation art = new UserRecommendation();
        art.setUserId(CURRENT_USER_ID);
        art.setTag("art");
        when(recommendationMapper.selectList(any())).thenReturn(List.of(sports, art));
        Activity sportsActivity = new Activity();
        sportsActivity.setId(10L);
        sportsActivity.setCreatorId(2L);
        sportsActivity.setTag("sports");
        Activity artActivity = new Activity();
        artActivity.setId(11L);
        artActivity.setCreatorId(3L);
        artActivity.setTag("art");
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(artActivity, sportsActivity));
        Questionnaire artQuestionnaire = questionnaire(2L, 11L, 1);
        Questionnaire sportsQuestionnaire = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectList(any()))
                .thenReturn(List.of(artQuestionnaire, sportsQuestionnaire));
        when(activityService.listByIds(any())).thenReturn(List.of(sportsActivity, artActivity));
        when(likeMapper.selectList(any())).thenReturn(List.of());
        when(responseMapper.selectList(any())).thenReturn(List.of());

        PageVO<QuestionnaireVO> result = service.listRecommended(new PageQuery());

        assertEquals(1L, result.getRecords().get(0).getId().longValue());
        assertEquals(2L, result.getRecords().get(1).getId().longValue());
    }

    @Test
    @DisplayName("空列表进入补全辅助方法时直接返回")
    void enrichmentHelpersIgnoreEmptyVos() {
        ReflectionTestUtils.invokeMethod(service, "fillLikeInfo", List.of());
        ReflectionTestUtils.invokeMethod(service, "fillRegisteredInfo", List.of());

        verifyNoInteractions(likeMapper, responseMapper);
    }

    @Test
    @DisplayName("截止不存在的问卷是空操作")
    void closeMissingQuestionnaireDoesNothing() {
        when(questionnaireMapper.selectById(99L)).thenReturn(null);

        service.close(99L);

        verifyNoInteractions(activityService);
        verify(questionnaireMapper, never()).updateById(any(Questionnaire.class));
    }

    @Test
    @DisplayName("活动不存在时问卷详情仍返回基础信息")
    void detailWithoutActivityReturnsBasicInfo() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(activityService.getById(10L)).thenReturn(null);
        when(likeMapper.selectList(any())).thenReturn(List.of());
        when(responseMapper.selectList(any())).thenReturn(List.of());

        QuestionnaireVO vo = service.detail(1L);

        assertEquals(1L, vo.getId());
        assertTrue(vo.getActivityTitle() == null);
    }

    @Test
    @DisplayName("报名时活动和用户都缺失仍能提交，用户显示未知")
    void submitResponseWithoutActivityAndUser() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        q.setType(1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(activityService.getById(10L)).thenReturn(null);
        when(userService.getById(CURRENT_USER_ID)).thenReturn(null);
        when(responseMapper.selectOne(any())).thenReturn(null);

        service.submitResponse(1L, new ResponseSubmitDTO());

        ArgumentCaptor<QuestionnaireResponse> captor = ArgumentCaptor.forClass(QuestionnaireResponse.class);
        verify(responseMapper).insert(captor.capture());
        assertEquals("未知用户", captor.getValue().getRespondentName());
        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("报名时活动没有结束时间也允许提交")
    void submitResponseAllowsActivityWithoutEndTime() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        q.setType(1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        Activity activity = new Activity();
        activity.setId(10L);
        when(activityService.getById(10L)).thenReturn(activity);
        when(responseMapper.selectOne(any())).thenReturn(null);

        service.submitResponse(1L, new ResponseSubmitDTO());

        verify(responseMapper).insert(any(QuestionnaireResponse.class));
    }

    @Test
    @DisplayName("重复提交时用户不存在，答卷显示未知用户")
    void submitExistingResponseWithoutUser() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        q.setType(2);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(userService.getById(CURRENT_USER_ID)).thenReturn(null);
        QuestionnaireResponse existing = new QuestionnaireResponse();
        existing.setQuestionnaireId(1L);
        when(responseMapper.selectOne(any())).thenReturn(existing);

        service.submitResponse(1L, new ResponseSubmitDTO());

        assertEquals("未知用户", existing.getRespondentName());
        verify(responseMapper).updateById(existing);
    }

    @Test
    @DisplayName("报名明细不传状态时不过滤")
    void listResponsesWithoutStatus() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(responseMapper.selectList(any())).thenReturn(List.of());

        assertTrue(service.listResponses(1L, null).isEmpty());
    }

    @Test
    @DisplayName("统计忽略没有提交时间的答卷")
    void statisticsIgnoreResponseWithoutSubmitTime() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setStatus(1);
        when(responseMapper.selectList(any())).thenReturn(List.of(response));

        ResponseStatisticsVO vo = service.statistics(1L);

        assertEquals(1L, vo.getTotal().longValue());
        assertTrue(vo.getTimeline().isEmpty());
    }

    @Test
    @DisplayName("导出兼容空状态和已取消状态")
    void exportHandlesNullAndCancelledStatus() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        QuestionnaireResponse unknown = new QuestionnaireResponse();
        unknown.setRespondentName("甲");
        QuestionnaireResponse cancelled = new QuestionnaireResponse();
        cancelled.setRespondentName("乙");
        cancelled.setStatus(2);
        when(responseMapper.selectList(any())).thenReturn(List.of(unknown, cancelled));

        byte[] bytes = service.exportResponses(1L);

        assertTrue(bytes.length > 0);
    }

    @Test
    @DisplayName("自动截止忽略没有结束时间的活动")
    void closeExpiredIgnoresActivityWithoutEndTime() {
        when(questionnaireMapper.selectList(any())).thenReturn(List.of(questionnaire(1L, 10L, 1)));
        Activity activity = new Activity();
        activity.setId(10L);
        when(activityService.listByIds(any())).thenReturn(List.of(activity));

        assertEquals(0, service.closeExpiredQuestionnaires());
        verify(questionnaireMapper, never()).updateById(any(Questionnaire.class));
    }

    @Test
    @DisplayName("已发布的反馈问卷直接复用")
    void ensureFeedbackQuestionnaireReusesPublishedOne() {
        Questionnaire existing = questionnaire(5L, 10L, 1);
        existing.setType(2);
        when(questionnaireMapper.selectOne(any(), eq(true))).thenReturn(existing);

        assertEquals(5L, service.ensureFeedbackQuestionnaire(10L));
        verify(questionnaireMapper, never()).updateById(any(Questionnaire.class));
    }

    @Test
    @DisplayName("点赞时活动不存在仍上报行为，标签为空")
    void likeWithoutActivityPublishesNullTag() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(likeMapper.selectCount(any())).thenReturn(0L);
        when(activityService.getById(10L)).thenReturn(null);

        service.like(1L);

        verify(behaviorPublisher).publish(eq(CURRENT_USER_ID), eq(1L), eq(10L),
                isNull(), eq(UserBehaviorPublisher.TYPE_LIKE), eq(0));
    }

    @Test
    @DisplayName("兴趣推荐排除当前用户已报名的问卷")
    void listRecommendedExcludesRegisteredQuestionnaire() {
        UserRecommendation interest = new UserRecommendation();
        interest.setUserId(CURRENT_USER_ID);
        interest.setTag("sports");
        when(recommendationMapper.selectList(any())).thenReturn(List.of(interest));
        QuestionnaireResponse registered = new QuestionnaireResponse();
        registered.setQuestionnaireId(1L);
        registered.setStatus(1);
        when(responseMapper.selectList(any())).thenReturn(List.of(registered));
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTag("sports");
        when(activityService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(activity));
        when(questionnaireMapper.selectList(any()))
                .thenReturn(List.of(questionnaire(1L, 10L, 1)));

        PageVO<QuestionnaireVO> result = service.listRecommended(new PageQuery());

        assertEquals(0L, result.getTotal().longValue());
        assertTrue(result.getRecords().isEmpty());
    }

    @Test
    @DisplayName("上报点赞行为时活动缺失使用空标签")
    void reportBehaviorLikeWithoutActivity() {
        Questionnaire q = questionnaire(1L, 10L, 1);
        when(questionnaireMapper.selectById(1L)).thenReturn(q);
        when(activityService.getById(10L)).thenReturn(null);
        BehaviorReportDTO dto = new BehaviorReportDTO();
        dto.setQuestionnaireId(1L);
        dto.setType(UserBehaviorPublisher.TYPE_LIKE);
        dto.setDurationSeconds(8);

        service.reportBehavior(dto);

        verify(behaviorPublisher).publish(eq(CURRENT_USER_ID), eq(1L), eq(10L),
                isNull(), eq(UserBehaviorPublisher.TYPE_LIKE), eq(8));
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

    // ===== 新增：创建人禁填、我的答卷回显、按题目统计 =====

    /** 覆盖单选 / 多选 / 填空三种题型的题目定义 */
    private static final String QUESTIONS = """
            [{"title":"是否参加","type":"single","required":true,"options":["参加","不参加"]},
             {"title":"感兴趣的环节","type":"multiple","required":false,"options":["观影","讨论","聚餐"]},
             {"title":"期待","type":"text","required":false}]
            """;

    @Test
    @DisplayName("活动创建人填写自己活动的问卷被拒绝，返回 403")
    void creatorCannotSubmit() {
        Questionnaire q = questionnaire(2L, 20L, 1);
        when(questionnaireMapper.selectById(2L)).thenReturn(q);
        // 当前登录人（CURRENT_USER_ID）就是活动创建人
        Activity own = new Activity();
        own.setId(20L);
        own.setCreatorId(CURRENT_USER_ID);
        own.setEndTime(LocalDateTime.now().plusDays(3));
        when(activityService.getById(20L)).thenReturn(own);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.submitResponse(2L, submitDto()));

        assertEquals(ResultCode.FORBIDDEN.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("创建人"));
        verify(responseMapper, never()).insert(any(QuestionnaireResponse.class));
    }

    @Test
    @DisplayName("查询我的答卷：已报名返回本人答卷内容")
    void getMyResponseReturnsMine() {
        when(questionnaireMapper.selectById(3L)).thenReturn(questionnaire(3L, 30L, 1));
        QuestionnaireResponse mine = myResponse(1, "[{\"question\":\"是否参加\",\"answer\":\"参加\"}]");
        when(responseMapper.selectOne(any())).thenReturn(mine);

        QuestionnaireResponseVO vo = service.getMyResponse(3L);

        assertEquals(mine.getAnswer(), vo.getAnswer());
        assertEquals("张三", vo.getRespondentName());
    }

    @Test
    @DisplayName("查询我的答卷：未报名返回 null")
    void getMyResponseReturnsNullWhenAbsent() {
        when(questionnaireMapper.selectById(3L)).thenReturn(questionnaire(3L, 30L, 1));
        when(responseMapper.selectOne(any())).thenReturn(null);

        assertNull(service.getMyResponse(3L));
    }

    @Test
    @DisplayName("统计按题目聚合：单选计数、多选逐项累加、填空收集原文，已取消不参与")
    void statisticsAggregatesPerQuestion() {
        Questionnaire q = questionnaire(4L, 40L, 1);
        q.setQuestions(QUESTIONS);
        when(questionnaireMapper.selectById(4L)).thenReturn(q);
        when(responseMapper.selectList(any())).thenReturn(List.of(
                myResponse(1, """
                        [{"question":"是否参加","answer":"参加"},
                         {"question":"感兴趣的环节","answer":["观影","讨论"]},
                         {"question":"期待","answer":"希望安静观影"}]
                        """),
                myResponse(1, """
                        [{"question":"是否参加","answer":"不参加"},
                         {"question":"感兴趣的环节","answer":["观影"]},
                         {"question":"期待","answer":"想看科幻片"}]
                        """),
                // 已取消的报名不计入题目统计
                myResponse(2, """
                        [{"question":"是否参加","answer":"参加"},
                         {"question":"感兴趣的环节","answer":["聚餐"]},
                         {"question":"期待","answer":"应被忽略"}]
                        """)));

        ResponseStatisticsVO stats = service.statistics(4L);

        assertEquals(3L, stats.getTotal());
        List<QuestionStatVO> questions = stats.getQuestions();
        assertEquals(3, questions.size());
        assertEquals(Map.of("参加", 1, "不参加", 1), toMap(questions.get(0).getOptions()));
        assertEquals(Map.of("观影", 2, "讨论", 1, "聚餐", 0), toMap(questions.get(1).getOptions()));
        assertEquals(List.of("希望安静观影", "想看科幻片"), questions.get(2).getTextAnswers());
    }

    @Test
    @DisplayName("答卷 JSON 非法时统计不抛异常，按未作答处理")
    void statisticsToleratesBrokenAnswer() {
        Questionnaire q = questionnaire(4L, 40L, 1);
        q.setQuestions(QUESTIONS);
        when(questionnaireMapper.selectById(4L)).thenReturn(q);
        when(responseMapper.selectList(any())).thenReturn(List.of(myResponse(1, "not-a-json")));

        ResponseStatisticsVO stats = service.statistics(4L);

        assertEquals(0, stats.getQuestions().get(0).getAnsweredCount());
        assertTrue(stats.getQuestions().get(2).getTextAnswers() == null
                || stats.getQuestions().get(2).getTextAnswers().isEmpty());
    }

    /** 构造指定状态与答卷内容的报名记录 */
    private QuestionnaireResponse myResponse(int status, String answer) {
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setQuestionnaireId(4L);
        response.setRespondentId(CURRENT_USER_ID);
        response.setRespondentName("张三");
        response.setAnswer(answer);
        response.setStatus(status);
        response.setSubmitTime(LocalDateTime.now());
        return response;
    }

    /** 提交用的答卷 DTO */
    private ResponseSubmitDTO submitDto() {
        ResponseSubmitDTO dto = new ResponseSubmitDTO();
        dto.setAnswer("[{\"question\":\"是否参加\",\"answer\":\"参加\"}]");
        return dto;
    }

    /** 选项列表转 Map，便于整体比对 */
    private Map<String, Integer> toMap(List<OptionCountVO> options) {
        return options.stream().collect(Collectors.toMap(OptionCountVO::getLabel, OptionCountVO::getCount));
    }
}
