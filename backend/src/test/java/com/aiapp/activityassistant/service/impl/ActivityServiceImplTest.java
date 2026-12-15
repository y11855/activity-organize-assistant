package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.agent.ActivityAgent;
import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.IdempotentKeyGenerator;
import com.aiapp.activityassistant.dto.ActivityGenerateDTO;
import com.aiapp.activityassistant.dto.ActivitySaveDTO;
import com.aiapp.activityassistant.entity.Activity;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
