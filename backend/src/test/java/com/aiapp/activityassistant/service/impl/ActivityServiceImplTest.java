package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.agent.ActivityAgent;
import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.IdempotentKeyGenerator;
import com.aiapp.activityassistant.dto.ActivityGenerateDTO;
import com.aiapp.activityassistant.dto.ActivitySaveDTO;
import com.aiapp.activityassistant.dto.QuestionDraftDTO;
import com.aiapp.activityassistant.dto.ReminderDraftDTO;
import com.aiapp.activityassistant.dto.TaskAssignDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Material;
import com.aiapp.activityassistant.entity.Message;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.entity.Reminder;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.mapper.MaterialMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.mapper.ReminderMapper;
import com.aiapp.activityassistant.service.ActivitySearchService;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.TaskService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ActivityDraftVO;
import com.aiapp.activityassistant.vo.ActivityVO;
import com.aiapp.activityassistant.vo.MaterialVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：活动权限校验、AI 生成入口、复盘与成员解析。
 */
@ExtendWith(MockitoExtension.class)
class ActivityServiceImplTest {

    private static final Long CURRENT_USER_ID = 1L;

    @Mock
    private MaterialMapper materialMapper;
    @Mock
    private TaskService taskService;
    @Mock
    private RedisService redisService;
    @Mock
    private QuestionnaireMapper questionnaireMapper;
    @Mock
    private QuestionnaireResponseMapper questionnaireResponseMapper;
    @Mock
    private ReminderMapper reminderMapper;
    @Mock
    private MessageService messageService;
    @Mock
    private UserService userService;
    @Mock
    private IdempotentKeyGenerator idempotentKeyGenerator;
    @Mock
    private ActivityEventPublisher eventPublisher;
    @Mock
    private ActivitySearchService activitySearchService;
    @Mock
    private ObjectMapper draftMapper;
    @Mock
    private ActivityMapper activityMapper;
    @Mock
    private ActivityAgent activityAgent;

    private ActivityServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ActivityServiceImpl(materialMapper, taskService, redisService,
                questionnaireMapper, questionnaireResponseMapper, reminderMapper, messageService,
                userService, idempotentKeyGenerator, eventPublisher, activitySearchService, draftMapper);
        ReflectionTestUtils.setField(service, "baseMapper", activityMapper);
        ReflectionTestUtils.setField(service, "activityAgent", activityAgent);
        for (Class<?> entity : List.of(Activity.class, Material.class, TaskAssignment.class,
                Questionnaire.class, Reminder.class, QuestionnaireResponse.class, Message.class)) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
        }
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of("member"), List.of("activity:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("创建活动时非法标签直接拒绝")
    void createRejectsInvalidTag() {
        ActivitySaveDTO dto = new ActivitySaveDTO();
        dto.setTag("not-a-tag");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.create(dto));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
        verifyNoInteractions(activityMapper, eventPublisher);
    }

    @Test
    @DisplayName("活动不存在时 checkAccess 抛 NOT_FOUND")
    void checkAccessMissingActivity() {
        when(activityMapper.selectById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.checkAccess(99L));

        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("活动创建人可以通过 checkAccess")
    void checkAccessAllowsCreator() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        service.checkAccess(1L);

        verify(activityMapper).selectById(1L);
    }

    @Test
    @DisplayName("活动成员可以通过 checkAccess")
    void checkAccessAllowsMember() {
        Activity activity = activity(1L, 2L, "[1,3]");
        when(activityMapper.selectById(1L)).thenReturn(activity);

        service.checkAccess(1L);
    }

    @Test
    @DisplayName("非成员访问活动会被拒绝")
    void checkAccessRejectsNonMember() {
        Activity activity = activity(1L, 2L, "[3]");
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.checkAccess(1L));

        assertEquals(ResultCode.FORBIDDEN.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("拥有 manage 权限的用户可以管理任意活动")
    void checkManageAllowsPermissionHolder() {
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of("admin"),
                List.of("activity:view", "activity:manage"));
        Activity activity = activity(1L, 2L, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        service.checkManage(1L, "activity:manage");
    }

    @Test
    @DisplayName("既不是创建人也没有管理权限时 checkManage 拒绝")
    void checkManageRejectsUnprivilegedUser() {
        Activity activity = activity(1L, 2L, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.checkManage(1L, "task:manage"));

        assertEquals(ResultCode.FORBIDDEN.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("未勾选任何 AI 生成项时 generate 拒绝")
    void generateRejectsEmptyOptions() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        ActivityGenerateDTO options = new ActivityGenerateDTO();
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.generate(1L, options));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
        verify(activityMapper, never()).updateById(any(Activity.class));
        verifyNoInteractions(activityAgent);
    }

    @Test
    @DisplayName("生成复盘会调用 Agent 并清理详情缓存")
    void generateReviewDelegatesToAgentAndEvictsCache() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(activityAgent.review(1L)).thenReturn("复盘总结");

        String review = service.generateReview(1L);

        assertEquals("复盘总结", review);
        verify(activityAgent).review(1L);
        verify(redisService).delete("cache:activity:detail:1");
    }

    @Test
    @DisplayName("listMemberIds 合并创建人与 JSON 成员并去重")
    void listMemberIdsMergesCreatorAndMembers() {
        Activity activity = activity(1L, 1L, "[2,3,1]");
        when(activityMapper.selectById(1L)).thenReturn(activity);

        List<Long> members = service.listMemberIds(1L);

        assertEquals(List.of(1L, 2L, 3L), members);
    }

    @Test
    @DisplayName("evictDetailCache 删除对应活动详情缓存")
    void evictDetailCacheDeletesRedisKey() {
        service.evictDetailCache(5L);

        verify(redisService).delete("cache:activity:detail:5");
    }

    @Test
    @DisplayName("创建活动会保存成员、通知参与者并发布创建事件")
    void createPersistsAndNotifiesMembers() {
        ActivitySaveDTO dto = new ActivitySaveDTO();
        dto.setTitle("元旦晚会");
        dto.setTag("sports");
        dto.setLocation("操场");
        dto.setMemberIds(List.of(1L, 2L, 2L, 3L));
        doAnswer(invocation -> {
            Activity activity = invocation.getArgument(0);
            activity.setId(99L);
            return 1;
        }).when(activityMapper).insert(any(Activity.class));

        Long id = service.create(dto);

        assertEquals(99L, id);
        ArgumentCaptor<Activity> captor = ArgumentCaptor.forClass(Activity.class);
        verify(activityMapper).insert(captor.capture());
        Activity saved = captor.getValue();
        assertEquals("元旦晚会", saved.getTitle());
        assertEquals("sports", saved.getTag());
        assertEquals(CURRENT_USER_ID, saved.getCreatorId());
        assertEquals(0, saved.getStatus());
        assertEquals(0, saved.getDraftStatus());
        assertTrue(saved.getMemberIds().contains("2"));
        verify(eventPublisher).publish(eq(ActivityEventType.ACTIVITY_CREATED),
                eq(CURRENT_USER_ID), eq(99L), eq("创建活动：元旦晚会"));
        verify(messageService).send(eq(2L), eq("活动参与通知：元旦晚会"),
                contains("你已参与活动「元旦晚会」"), eq(99L), eq(MessageType.ACTIVITY_JOINED));
        verify(messageService).send(eq(3L), eq("活动参与通知：元旦晚会"),
                contains("你已参与活动「元旦晚会」"), eq(99L), eq(MessageType.ACTIVITY_JOINED));
        verify(messageService, never()).send(eq(CURRENT_USER_ID), anyString(), anyString(),
                eq(99L), eq(MessageType.ACTIVITY_JOINED));
    }

    @Test
    @DisplayName("草稿为空时抛 PRECONDITION_FAILED，有内容时返回解析结果")
    void draftReadsContentOrRejectsEmpty() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setDraftContent(null);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        BusinessException empty = assertThrows(BusinessException.class, () -> service.draft(1L));
        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), empty.getCode());

        activity.setDraftContent("{\"planContent\":\"策划\"}");
        ActivityDraftVO draft = new ActivityDraftVO();
        draft.setPlanContent("策划");
        when(draftMapper.readValue("{\"planContent\":\"策划\"}", ActivityDraftVO.class)).thenReturn(draft);

        assertSame(draft, service.draft(1L));
    }

    @Test
    @DisplayName("草稿 JSON 解析失败返回 SERVER_ERROR")
    void draftInvalidJsonThrowsServerError() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setDraftContent("bad-json");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("bad-json", ActivityDraftVO.class))
                .thenThrow(new RuntimeException("bad json"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.draft(1L));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("待确认草稿可以编辑并同步策划内容")
    void updateDraftSavesContentAndPlan() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(5);
        activity.setDraftStatus(1);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        ActivityDraftVO draft = new ActivityDraftVO();
        draft.setPlanContent("新的策划");
        when(draftMapper.writeValueAsString(draft)).thenReturn("{\"planContent\":\"新的策划\"}");

        service.updateDraft(1L, draft);

        assertEquals("{\"planContent\":\"新的策划\"}", activity.getDraftContent());
        assertEquals("新的策划", activity.getPlanContent());
        verify(activityMapper).updateById(activity);
        verify(redisService).delete("cache:activity:detail:1");
    }

    @Test
    @DisplayName("非待确认状态不允许编辑草稿")
    void updateDraftRejectsWrongState() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(2);
        activity.setDraftStatus(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.updateDraft(1L, new ActivityDraftVO()));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
        verify(activityMapper, never()).updateById(activity);
    }

    @Test
    @DisplayName("确认发布会把物料、任务、问卷与提醒正式落库并更新索引")
    void publishPersistsDraftAndIndexesActivity() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTitle("元旦晚会");
        activity.setStatus(5);
        activity.setDraftStatus(1);
        activity.setDraftContent("draft-json");
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setQuestionnaire(true);
        ActivityDraftVO draft = new ActivityDraftVO();
        draft.setOptions(options);
        MaterialVO material = new MaterialVO();
        material.setName("横幅");
        draft.setMaterials(List.of(material));
        TaskAssignDTO task = new TaskAssignDTO();
        task.setTitle("采购物资");
        draft.setTasks(List.of(task));
        QuestionDraftDTO question = new QuestionDraftDTO();
        question.setTitle("是否参加");
        draft.setQuestions(List.of(question));
        ReminderDraftDTO reminder = new ReminderDraftDTO();
        reminder.setTitle("活动提醒");
        reminder.setTriggerTime(LocalDateTime.now().plusHours(1));
        reminder.setTargetUserId(CURRENT_USER_ID);
        draft.setReminders(List.of(reminder));
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("draft-json", ActivityDraftVO.class)).thenReturn(draft);
        when(draftMapper.writeValueAsString(any())).thenReturn("[]");
        when(questionnaireMapper.selectOne(any())).thenReturn(null);

        service.publish(1L);

        assertEquals(2, activity.getStatus());
        assertEquals(2, activity.getDraftStatus());
        assertNull(activity.getDraftContent());
        verify(materialMapper).insert(any(Material.class));
        verify(taskService).assign(task);
        verify(questionnaireMapper).insert(any(Questionnaire.class));
        verify(reminderMapper).insert(any(Reminder.class));
        verify(activityMapper).updateById(activity);
        verify(eventPublisher).publish(eq(ActivityEventType.ACTIVITY_PUBLISHED),
                eq(CURRENT_USER_ID), eq(1L), eq("发布活动：元旦晚会"));
        verify(activitySearchService).index(activity);
        verify(redisService).delete("cache:activity:detail:1");
    }

    @Test
    @DisplayName("非待确认状态不能发布")
    void publishRejectsWrongState() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(2);
        activity.setDraftStatus(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.publish(1L));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
        verifyNoInteractions(materialMapper, taskService, questionnaireMapper);
    }

    @Test
    @DisplayName("取消活动（保留记录）会截止问卷、取消提醒并移出搜索索引")
    void cancelKeepsRecord() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTitle("元旦晚会");
        activity.setStatus(0);
        activity.setDraftContent("draft");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        Questionnaire questionnaire = new Questionnaire();
        questionnaire.setId(5L);
        questionnaire.setActivityId(1L);
        questionnaire.setStatus(1);
        Reminder reminder = new Reminder();
        reminder.setId(6L);
        reminder.setActivityId(1L);
        reminder.setStatus(0);
        when(questionnaireMapper.selectList(any())).thenReturn(List.of(questionnaire));
        when(reminderMapper.selectList(any())).thenReturn(List.of(reminder));

        service.cancel(1L, false);

        assertEquals(4, activity.getStatus());
        assertEquals(0, activity.getDraftStatus());
        assertNull(activity.getDraftContent());
        assertEquals(2, questionnaire.getStatus());
        assertEquals(2, reminder.getStatus());
        verify(questionnaireMapper).updateById(questionnaire);
        verify(reminderMapper).updateById(reminder);
        verify(activityMapper, never()).deleteById(any());
        verify(activitySearchService).delete(1L);
        verify(eventPublisher).publish(eq(ActivityEventType.ACTIVITY_CANCELLED),
                eq(CURRENT_USER_ID), eq(1L), eq("取消活动：元旦晚会"));
    }

    @Test
    @DisplayName("取消活动并删除记录会级联清理关联数据")
    void cancelDeletesRecordAndRelatedData() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTitle("元旦晚会");
        activity.setStatus(2);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(questionnaireMapper.selectList(any())).thenReturn(List.of());
        when(reminderMapper.selectList(any())).thenReturn(List.of());

        service.cancel(1L, true);

        verify(questionnaireResponseMapper).delete(any());
        verify(questionnaireMapper).delete(any());
        verify(taskService).remove(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        verify(materialMapper).delete(any());
        verify(reminderMapper).delete(any());
        verify(messageService).remove(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class));
        verify(activityMapper).deleteById(1L);
        verify(activitySearchService).delete(1L);
    }

    @Test
    @DisplayName("AI 生成中的活动不允许取消")
    void cancelRejectsGeneratingActivity() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(1);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.cancel(1L, false));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
        verifyNoInteractions(questionnaireMapper, reminderMapper, activitySearchService);
    }

    @Test
    @DisplayName("详情缓存命中时直接返回，不查询物料和任务")
    void detailReturnsCache() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        ActivityVO cached = new ActivityVO();
        when(redisService.get("cache:activity:detail:1")).thenReturn(cached);

        assertSame(cached, service.detail(1L));
        verifyNoInteractions(materialMapper, taskService);
    }

    @Test
    @DisplayName("详情缓存未命中时聚合成员的姓名、物料与任务并回填缓存")
    void detailBuildsAndCachesVO() {
        Activity activity = activity(1L, CURRENT_USER_ID, "[2,3]");
        activity.setTitle("元旦晚会");
        activity.setTag("sports");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(redisService.get("cache:activity:detail:1")).thenReturn(null);
        com.aiapp.activityassistant.entity.User second = new com.aiapp.activityassistant.entity.User();
        second.setId(2L);
        second.setNickname("张三");
        com.aiapp.activityassistant.entity.User third = new com.aiapp.activityassistant.entity.User();
        third.setId(3L);
        third.setUsername("wangwu");
        User creator = new User();
        creator.setId(CURRENT_USER_ID);
        creator.setNickname("发起人");
        when(userService.listByIds(any())).thenReturn(List.of(second, third));
        when(userService.getById(CURRENT_USER_ID)).thenReturn(creator);
        Material material = new Material();
        material.setId(1L);
        material.setName("横幅");
        when(materialMapper.selectList(any())).thenReturn(List.of(material));
        TaskAssignment task = new TaskAssignment();
        task.setId(2L);
        task.setTitle("采购");
        when(taskService.listByActivity(1L)).thenReturn(List.of(task));

        ActivityVO vo = service.detail(1L);

        assertEquals("元旦晚会", vo.getTitle());
        assertEquals("运动", vo.getTagName());
        assertEquals("发起人", vo.getCreatorName());
        assertEquals(List.of(1L, 2L, 3L), vo.getMemberIds());
        assertEquals(List.of("张三", "wangwu"), vo.getMemberNames());
        assertEquals(1, vo.getMaterials().size());
        assertEquals(1, vo.getTasks().size());
        // 回填时 TTL 带 ±10% 抖动，具体值由 RedisService.jitter 决定，这里只校验写入并带过期时间
        verify(redisService).set(eq("cache:activity:detail:1"), eq(vo), any(Duration.class));
    }

    @Test
    @DisplayName("我的活动分页返回当前用户创建的活动并映射标签")
    void listMineMapsPage() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTag("sports");
        Page<Activity> page = new Page<>(1, 10);
        page.setRecords(List.of(activity));
        page.setTotal(1);
        when(activityMapper.selectPage(any(Page.class), any())).thenReturn(page);

        PageVO<ActivityVO> result = service.listMine(new PageQuery());

        assertEquals(1L, result.getTotal().longValue());
        assertEquals("运动", result.getRecords().get(0).getTagName());
    }

    @Test
    @DisplayName("我的参与按成员 JSON 过滤并在内存中分页")
    void listParticipatedFiltersByMemberIds() {
        Activity joined = activity(1L, 2L, "[1,2]");
        joined.setTag("sports");
        Activity other = activity(2L, 3L, "[4]");
        when(activityMapper.selectList(any())).thenReturn(List.of(joined, other));
        com.aiapp.activityassistant.entity.User user = new com.aiapp.activityassistant.entity.User();
        user.setId(1L);
        user.setNickname("张三");
        when(userService.listByIds(any())).thenReturn(List.of(user));

        PageVO<ActivityVO> result = service.listParticipated(new PageQuery());

        assertEquals(1L, result.getTotal().longValue());
        assertEquals(1L, result.getRecords().get(0).getId());
        assertEquals("运动", result.getRecords().get(0).getTagName());
        assertEquals(List.of("张三"), result.getRecords().get(0).getMemberNames());
    }

    @Test
    @DisplayName("确认任务按负责人分组发送通知并记录已通知")
    void confirmTasksNotifiesAssignees() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTitle("元旦晚会");
        activity.setStatus(2);
        activity.setTasksNotified(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        TaskAssignment first = new TaskAssignment();
        first.setId(1L);
        first.setAssigneeId(2L);
        first.setTitle("采购");
        first.setDeadline(LocalDateTime.now().plusHours(1));
        first.setDescription("提前联系商家");
        TaskAssignment second = new TaskAssignment();
        second.setId(2L);
        second.setAssigneeId(2L);
        second.setTitle("宣传");
        second.setDescription("   ");
        TaskAssignment third = new TaskAssignment();
        third.setId(3L);
        third.setAssigneeId(3L);
        third.setTitle("场地");
        when(taskService.listByActivity(1L)).thenReturn(List.of(first, second, third));

        int notified = service.confirmTasks(1L);

        assertEquals(2, notified);
        assertEquals(1, activity.getTasksNotified());
        verify(messageService).send(eq(2L), eq("活动任务通知：元旦晚会"),
                contains("2 项任务"), eq(1L), eq(MessageType.TASK_ASSIGNED));
        verify(messageService).send(eq(3L), eq("活动任务通知：元旦晚会"),
                contains("1 项任务"), eq(1L), eq(MessageType.TASK_ASSIGNED));
        verify(activityMapper).updateById(activity);
        verify(redisService).delete("cache:activity:detail:1");
    }

    @Test
    @DisplayName("确认任务拒绝空任务和全部未指定负责人的任务")
    void confirmTasksRejectsEmptyOrUnassigned() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(2);
        activity.setTasksNotified(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(taskService.listByActivity(1L)).thenReturn(List.of(), List.of(new TaskAssignment()));

        BusinessException empty = assertThrows(BusinessException.class, () -> service.confirmTasks(1L));
        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), empty.getCode());
        BusinessException unassigned = assertThrows(BusinessException.class, () -> service.confirmTasks(1L));
        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), unassigned.getCode());
        verifyNoInteractions(messageService);
    }

    @Test
    @DisplayName("确认任务拒绝未发布和已通知过的活动")
    void confirmTasksRejectsUnpublishedOrAlreadyNotified() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException unpublished = assertThrows(BusinessException.class,
                () -> service.confirmTasks(1L));
        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), unpublished.getCode());

        activity.setStatus(2);
        activity.setTasksNotified(1);
        BusinessException notified = assertThrows(BusinessException.class,
                () -> service.confirmTasks(1L));
        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), notified.getCode());
        verifyNoInteractions(taskService, messageService);
    }

    @Test
    @DisplayName("发布时未提供提醒会按活动开始时间创建默认提醒")
    void publishCreatesDefaultReminder() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTitle("元旦晚会");
        activity.setStartTime(LocalDateTime.now().plusDays(2));
        activity.setStatus(5);
        activity.setDraftStatus(1);
        activity.setDraftContent("draft-json");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("draft-json", ActivityDraftVO.class))
                .thenReturn(new ActivityDraftVO());
        User creator = new User();
        creator.setId(CURRENT_USER_ID);
        creator.setUsername("admin");
        when(userService.getById(CURRENT_USER_ID)).thenReturn(creator);

        service.publish(1L);

        ArgumentCaptor<Reminder> captor = ArgumentCaptor.forClass(Reminder.class);
        verify(reminderMapper).insert(captor.capture());
        Reminder reminder = captor.getValue();
        assertEquals("活动提醒：元旦晚会", reminder.getTitle());
        assertEquals(CURRENT_USER_ID, reminder.getTargetUserId());
        assertEquals("admin", reminder.getTargetUserName());
        assertEquals(0, reminder.getStatus());
    }

    @Test
    @DisplayName("生成接口按活动状态返回对应错误并覆盖状态标签分支")
    void generateRejectsAllUnsupportedStatuses() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        for (Integer status : Arrays.asList(null, 0, 1, 2, 3, 4, 5, 9)) {
            activity.setStatus(status);
            BusinessException exception = assertThrows(BusinessException.class,
                    () -> service.generate(1L, new ActivityGenerateDTO()));
            if (status != null && (status == 0 || status == 5)) {
                assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
            } else {
                assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
            }
        }
        verifyNoInteractions(activityAgent);
    }

    @Test
    @DisplayName("成员 JSON 异常时成员列表只保留创建人")
    void listMemberIdsToleratesMalformedJson() {
        Activity activity = activity(1L, CURRENT_USER_ID, "[bad");
        when(activityMapper.selectById(1L)).thenReturn(activity);

        assertEquals(List.of(CURRENT_USER_ID), service.listMemberIds(1L));
    }

    @Test
    @DisplayName("草稿序列化失败返回 SERVER_ERROR")
    void updateDraftSerializationFailure() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(5);
        activity.setDraftStatus(1);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.writeValueAsString(any())).thenThrow(new RuntimeException("bad"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.updateDraft(1L, new ActivityDraftVO()));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("勾选生成项后活动进入策划中并异步交给 Agent")
    void generateSelectedOptionsStartsDraftGeneration() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(0);
        activity.setDraftContent("旧草稿");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);

        service.generate(1L, options);

        assertEquals(1, activity.getStatus());
        assertEquals(0, activity.getDraftStatus());
        assertNull(activity.getDraftContent());
        assertNotNull(activity.getGenerateOptions());
        verify(activityMapper).updateById(activity);
        verify(redisService).delete("cache:activity:detail:1");
        verify(activityAgent).generateDraft(1L, options);
    }

    @Test
    @DisplayName("generate 未传生成选项时按空选项拒绝")
    void generateRejectsNullOptions() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.generate(1L, null));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
        verifyNoInteractions(activityAgent);
    }

    @Test
    @DisplayName("草稿内容为空白时视为未生成")
    void draftRejectsBlankContent() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setDraftContent("   ");
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class, () -> service.draft(1L));

        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("创建活动传入空成员列表不发送参与通知")
    void createWithEmptyMemberListSkipsNotifications() {
        ActivitySaveDTO dto = new ActivitySaveDTO();
        dto.setTitle("空成员列表活动");
        dto.setTag("sports");
        dto.setMemberIds(List.of());
        doAnswer(invocation -> {
            Activity saved = invocation.getArgument(0);
            saved.setId(99L);
            return 1;
        }).when(activityMapper).insert(any(Activity.class));

        Long id = service.create(dto);

        assertEquals(99L, id);
        verifyNoInteractions(messageService);
    }

    @Test
    @DisplayName("权限校验通过后活动消失时各管理方法都返回 NOT_FOUND")
    void managementMethodsRejectDisappearedActivityAfterPermissionCheck() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        when(activityMapper.selectById(1L))
                .thenReturn(activity, null, activity, null, activity, null,
                        activity, null, activity, null);

        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.generate(1L, new ActivityGenerateDTO())).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.draft(1L)).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class,
                        () -> service.updateDraft(1L, new ActivityDraftVO())).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.publish(1L)).getCode());
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.cancel(1L, false)).getCode());
    }

    @Test
    @DisplayName("发布时已有问卷就更新封面、题目和状态，并同步活动介绍")
    void publishUpdatesExistingQuestionnaireAndIntroduction() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTitle("元旦晚会");
        activity.setStatus(5);
        activity.setDraftStatus(1);
        activity.setDraftContent("draft-json");
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setQuestionnaire(true);
        ActivityDraftVO draft = new ActivityDraftVO();
        draft.setOptions(options);
        draft.setQuestions(List.of(new QuestionDraftDTO()));
        draft.setCoverImage("/new-cover.png");
        draft.setIntroduction("新的活动介绍");
        Questionnaire existing = new Questionnaire();
        existing.setId(8L);
        existing.setActivityId(1L);
        existing.setStatus(0);
        existing.setCoverImage("/old-cover.png");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("draft-json", ActivityDraftVO.class)).thenReturn(draft);
        when(draftMapper.writeValueAsString(any())).thenReturn("[{\"title\":\"是否参加\"}]");
        when(questionnaireMapper.selectOne(any())).thenReturn(existing);

        service.publish(1L);

        assertEquals("/new-cover.png", existing.getCoverImage());
        assertEquals("[{\"title\":\"是否参加\"}]", existing.getQuestions());
        assertEquals(1, existing.getStatus());
        assertEquals("新的活动介绍", activity.getIntroduction());
        verify(questionnaireMapper).updateById(existing);
    }

    @Test
    @DisplayName("创建提醒时空列表直接返回；发布时没有开始时间也跳过默认提醒")
    void emptyRemindersAndMissingStartTimeSkipReminderCreation() throws Exception {
        service.createReminders(1L, null);
        service.createReminders(1L, List.of());
        verifyNoInteractions(reminderMapper);

        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTitle("没有时间的活动");
        activity.setStatus(5);
        activity.setDraftStatus(1);
        activity.setDraftContent("draft-json");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("draft-json", ActivityDraftVO.class)).thenReturn(new ActivityDraftVO());

        service.publish(1L);

        verifyNoInteractions(reminderMapper);
    }

    @Test
    @DisplayName("活动已开始时默认提醒时间退化为当前时间后一分钟")
    void publishWithPastStartTimeCreatesSoonReminder() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setTitle("已经开始的活动");
        activity.setStartTime(LocalDateTime.now().minusMinutes(5));
        activity.setStatus(5);
        activity.setDraftStatus(1);
        activity.setDraftContent("draft-json");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("draft-json", ActivityDraftVO.class)).thenReturn(new ActivityDraftVO());
        LocalDateTime before = LocalDateTime.now();

        service.publish(1L);

        ArgumentCaptor<Reminder> captor = ArgumentCaptor.forClass(Reminder.class);
        verify(reminderMapper).insert(captor.capture());
        assertTrue(captor.getValue().getTriggerTime().isAfter(before));
    }

    @Test
    @DisplayName("详情聚合时成员为空仍解析创建人昵称")
    void detailWithNoMembersStillResolvesCreatorName() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(redisService.get("cache:activity:detail:1")).thenReturn(null);
        when(materialMapper.selectList(any())).thenReturn(List.of());
        when(taskService.listByActivity(1L)).thenReturn(List.of());
        User creator = new User();
        creator.setId(CURRENT_USER_ID);
        creator.setNickname("创建人");
        when(userService.getById(CURRENT_USER_ID)).thenReturn(creator);

        ActivityVO vo = service.detail(1L);

        assertTrue(vo.getMemberNames().isEmpty());
        assertEquals("创建人", vo.getCreatorName());
        verify(userService).getById(CURRENT_USER_ID);
    }

    @Test
    @DisplayName("创建活动未勾选成员时不发送参与通知")
    void createWithoutMembersSkipsNotifications() {
        ActivitySaveDTO dto = new ActivitySaveDTO();
        dto.setTitle("无成员活动");
        dto.setTag("sports");
        doAnswer(invocation -> {
            Activity saved = invocation.getArgument(0);
            saved.setId(99L);
            return 1;
        }).when(activityMapper).insert(any(Activity.class));

        Long id = service.create(dto);

        assertEquals(99L, id);
        verifyNoInteractions(messageService);
        verify(eventPublisher).publish(eq(ActivityEventType.ACTIVITY_CREATED),
                eq(CURRENT_USER_ID), eq(99L), eq("创建活动：无成员活动"));
    }

    @Test
    @DisplayName("参与通知发送失败不影响活动创建和事件发布")
    void createContinuesWhenJoinNotificationFails() {
        ActivitySaveDTO dto = new ActivitySaveDTO();
        dto.setTitle("通知失败活动");
        dto.setTag("sports");
        dto.setMemberIds(List.of(2L));
        doAnswer(invocation -> {
            Activity saved = invocation.getArgument(0);
            saved.setId(99L);
            return 1;
        }).when(activityMapper).insert(any(Activity.class));
        doThrow(new RuntimeException("mail down")).when(messageService)
                .send(eq(2L), anyString(), anyString(), eq(99L), eq(MessageType.ACTIVITY_JOINED));

        Long id = service.create(dto);

        assertEquals(99L, id);
        verify(eventPublisher).publish(eq(ActivityEventType.ACTIVITY_CREATED),
                eq(CURRENT_USER_ID), eq(99L), eq("创建活动：通知失败活动"));
    }

    @Test
    @DisplayName("权限校验通过后详情查询发现活动消失返回 NOT_FOUND")
    void detailRejectsActivityMissingAfterAccessCheck() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        when(activityMapper.selectById(1L)).thenReturn(activity, (Activity) null);

        BusinessException exception = assertThrows(BusinessException.class, () -> service.detail(1L));

        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("不存在的活动只穿透一次：校验失败即写入空值哨兵")
    void detailAndManageRejectMissingActivity() {
        when(activityMapper.selectById(1L)).thenReturn(null);

        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.detail(1L)).getCode());
        // 防穿透：不存在的 id 立刻被缓存成空值，后续请求不再查库
        verify(redisService).set("cache:activity:detail:1", "__NULL__", Duration.ofSeconds(30));
        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.checkManage(1L, "activity:manage")).getCode());
    }

    @Test
    @DisplayName("命中空值哨兵时直接按不存在处理，一次库都不查")
    void detailUsesNullCacheForMissingActivity() {
        when(redisService.get("cache:activity:detail:1")).thenReturn("__NULL__");

        assertEquals(ResultCode.NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.detail(1L)).getCode());
        verify(activityMapper, never()).selectById(1L);
    }

    @Test
    @DisplayName("热点缓存重建期间，抢不到锁的请求等待并复用他人重建好的缓存")
    void detailWaitsForRebuildWhenLockHeldByOthers() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        ActivityVO rebuilt = new ActivityVO();
        rebuilt.setCreatorName("发起人");
        rebuilt.setMemberIds(List.of(CURRENT_USER_ID));
        // 前两次读缓存都未命中（哨兵检查 + 正常读取），等待期间其他请求已回填
        when(redisService.get("cache:activity:detail:1")).thenReturn(null, null, rebuilt);
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);

        ActivityVO vo = service.detail(1L);

        assertSame(rebuilt, vo);
        // 只在权限校验时查了一次库，没有进入回源重建
        verify(activityMapper).selectById(1L);
        verify(redisService, never()).set(eq("cache:activity:detail:1"), any(ActivityVO.class), any(Duration.class));
    }

    @Test
    @DisplayName("缓存 TTL 抖动落在基准值的 ±10% 以内")
    void cacheTtlJitterStaysWithinTenPercent() {
        Duration base = Duration.ofMinutes(2);
        for (int i = 0; i < 200; i++) {
            long millis = RedisService.jitter(base).toMillis();
            assertTrue(millis >= base.toMillis() * 9 / 10 && millis <= base.toMillis() * 11 / 10,
                    "抖动超出 ±10%: " + millis);
        }
    }

    @Test
    @DisplayName("已取消活动不删除时再次取消会返回状态冲突")
    void cancelAlreadyCancelledWithoutDeleteIsRejected() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(4);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.cancel(1L, false));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("listMemberIds 在活动不存在时返回空列表")
    void listMemberIdsReturnsEmptyForMissingActivity() {
        when(activityMapper.selectById(1L)).thenReturn(null);

        assertTrue(service.listMemberIds(1L).isEmpty());
    }

    @Test
    @DisplayName("待确认但草稿未就绪时不能编辑")
    void updateDraftRejectsDraftNotReady() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(5);
        activity.setDraftStatus(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.updateDraft(1L, new ActivityDraftVO()));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("待确认但草稿未就绪时不能发布")
    void publishRejectsDraftNotReady() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(5);
        activity.setDraftStatus(0);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        BusinessException exception = assertThrows(BusinessException.class, () -> service.publish(1L));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("勾选问卷但草稿没有题目时不创建问卷")
    void publishWithoutQuestionsSkipsQuestionnaire() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(5);
        activity.setDraftStatus(1);
        activity.setDraftContent("draft-json");
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setQuestionnaire(true);
        ActivityDraftVO draft = new ActivityDraftVO();
        draft.setOptions(options);
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("draft-json", ActivityDraftVO.class)).thenReturn(draft);

        service.publish(1L);

        verifyNoInteractions(questionnaireMapper);
    }

    @Test
    @DisplayName("覆盖已有问卷时保留原封面，如果草稿没有新封面")
    void publishWithoutNewCoverKeepsExistingCover() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(5);
        activity.setDraftStatus(1);
        activity.setDraftContent("draft-json");
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setQuestionnaire(true);
        ActivityDraftVO draft = new ActivityDraftVO();
        draft.setOptions(options);
        draft.setQuestions(List.of(new QuestionDraftDTO()));
        Questionnaire existing = new Questionnaire();
        existing.setId(8L);
        existing.setActivityId(1L);
        existing.setStatus(0);
        existing.setCoverImage("/old-cover.png");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("draft-json", ActivityDraftVO.class)).thenReturn(draft);
        when(draftMapper.writeValueAsString(any())).thenReturn("[]");
        when(questionnaireMapper.selectOne(any())).thenReturn(existing);

        service.publish(1L);

        assertEquals("/old-cover.png", existing.getCoverImage());
        assertEquals(1, existing.getStatus());
        verify(questionnaireMapper).updateById(existing);
    }

    @Test
    @DisplayName("空提醒列表和空白介绍按缺省处理")
    void publishEmptyRemindersAndBlankIntroduction() throws Exception {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(5);
        activity.setDraftStatus(1);
        activity.setDraftContent("draft-json");
        ActivityDraftVO draft = new ActivityDraftVO();
        draft.setReminders(List.of());
        draft.setIntroduction("   ");
        when(activityMapper.selectById(1L)).thenReturn(activity);
        when(draftMapper.readValue("draft-json", ActivityDraftVO.class)).thenReturn(draft);

        service.publish(1L);

        assertNull(activity.getIntroduction());
        verifyNoInteractions(reminderMapper);
    }

    @Test
    @DisplayName("已取消活动在删除模式下允许被清理")
    void cancelAlreadyCancelledWithDeleteIsAllowed() {
        Activity activity = activity(1L, CURRENT_USER_ID, null);
        activity.setStatus(4);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        service.cancel(1L, true);

        verify(activityMapper).deleteById(1L);
    }

    @Test
    @DisplayName("拥有活动管理权限的用户可以访问非成员活动")
    void checkAccessAllowsActivityManager() {
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of("admin"),
                List.of("activity:view", "activity:manage"));
        Activity activity = activity(1L, 2L, null);
        when(activityMapper.selectById(1L)).thenReturn(activity);

        service.checkAccess(1L);

        verify(activityMapper).selectById(1L);
    }

    @Test
    @DisplayName("创建活动时标题和成员 ID 为空也能安全通知")
    void createWithNullTitleAndNullMemberSkipsNullMember() {
        ActivitySaveDTO dto = new ActivitySaveDTO();
        dto.setTag("sports");
        dto.setMemberIds(java.util.Arrays.asList((Long) null, 2L));
        doAnswer(invocation -> {
            Activity saved = invocation.getArgument(0);
            saved.setId(99L);
            return 1;
        }).when(activityMapper).insert(any(Activity.class));

        Long id = service.create(dto);

        assertEquals(99L, id);
        verify(messageService).send(eq(2L), eq("活动参与通知：活动"),
                contains("你已参与活动「活动」"), eq(99L), eq(MessageType.ACTIVITY_JOINED));
        verify(messageService, never()).send(eq(null), anyString(), anyString(), eq(99L),
                eq(MessageType.ACTIVITY_JOINED));
    }

    @Test
    @DisplayName("查询成员列表时创建人为空、成员串为空白会返回空列表")
    void listMemberIdsHandlesNullCreatorAndBlankMembers() {
        Activity activity = activity(1L, null, "   ");
        when(activityMapper.selectById(1L)).thenReturn(activity);

        assertTrue(service.listMemberIds(1L).isEmpty());
    }

    private Activity activity(Long id, Long creatorId, String memberIds) {
        Activity activity = new Activity();
        activity.setId(id);
        activity.setCreatorId(creatorId);
        activity.setMemberIds(memberIds);
        activity.setStatus(1);
        activity.setTitle("测试活动");
        activity.setTag("sports");
        return activity;
    }
}
