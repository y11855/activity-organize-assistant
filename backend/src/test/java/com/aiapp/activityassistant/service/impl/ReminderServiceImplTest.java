package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.IdempotentKeyGenerator;
import com.aiapp.activityassistant.dto.ReminderCreateDTO;
import com.aiapp.activityassistant.dto.ReminderUpdateDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Reminder;
import com.aiapp.activityassistant.mapper.ReminderMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.tool.ToolDispatcher;
import com.aiapp.activityassistant.tool.ToolResult;
import com.aiapp.activityassistant.vo.ReminderVO;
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
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：提醒创建、取消、更新与到期触发。
 */
@ExtendWith(MockitoExtension.class)
class ReminderServiceImplTest {

    private static final Long CURRENT_USER_ID = 1L;
    private static final LocalDateTime FUTURE = LocalDateTime.now().plusDays(1);

    @Mock
    private ActivityService activityService;
    @Mock
    private ToolDispatcher toolDispatcher;
    @Mock
    private ActivityEventPublisher eventPublisher;
    @Mock
    private ReminderMapper reminderMapper;

    private ReminderServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ReminderServiceImpl(activityService, toolDispatcher,
                new IdempotentKeyGenerator(), eventPublisher);
        ReflectionTestUtils.setField(service, "baseMapper", reminderMapper);
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of("member"), List.of("reminder:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("创建提醒默认目标用户为当前用户，状态待触发")
    void createDefaultsTargetUserAndStatus() {
        ReminderCreateDTO dto = new ReminderCreateDTO();
        dto.setActivityId(10L);
        dto.setTitle("活动提醒");
        dto.setContent("记得参加");
        dto.setTriggerTime(FUTURE);
        doAnswer(invocation -> {
            Reminder reminder = invocation.getArgument(0);
            reminder.setId(5L);
            return 1;
        }).when(reminderMapper).insert(any(Reminder.class));

        Long id = service.create(dto);

        assertEquals(5L, id);
        verify(activityService).checkAccess(10L);
        ArgumentCaptor<Reminder> captor = ArgumentCaptor.forClass(Reminder.class);
        verify(reminderMapper).insert(captor.capture());
        Reminder saved = captor.getValue();
        assertEquals(CURRENT_USER_ID, saved.getTargetUserId());
        assertEquals(0, saved.getStatus());
        assertEquals(0, saved.getRetryCount());
        assertEquals(64, saved.getIdempotentKey().length());
    }

    @Test
    @DisplayName("目标用户可以取消发给自己的提醒")
    void targetUserCanCancelReminder() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        when(reminderMapper.selectById(1L)).thenReturn(reminder);

        service.cancel(1L);

        assertEquals(2, reminder.getStatus());
        verify(reminderMapper).updateById(reminder);
        verifyNoInteractions(activityService);
    }

    @Test
    @DisplayName("非目标用户取消提醒需要活动管理权限")
    void nonTargetUserCancelChecksManagePermission() {
        Reminder reminder = reminder(1L, 2L, 0);
        when(reminderMapper.selectById(1L)).thenReturn(reminder);

        service.cancel(1L);

        verify(activityService).checkManage(10L, "reminder:manage");
        assertEquals(2, reminder.getStatus());
    }

    @Test
    @DisplayName("已取消的提醒不能再次取消")
    void cancelAlreadyCancelledReminderIsRejected() {
        when(reminderMapper.selectById(1L)).thenReturn(reminder(1L, CURRENT_USER_ID, 2));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.cancel(1L));

        assertEquals(ResultCode.REMINDER_ALREADY_CANCELLED.getCode(), exception.getCode());
        verify(reminderMapper, never()).updateById(any(Reminder.class));
    }

    @Test
    @DisplayName("已发送的提醒不能取消")
    void cancelSentReminderIsRejected() {
        when(reminderMapper.selectById(1L)).thenReturn(reminder(1L, CURRENT_USER_ID, 1));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.cancel(1L));

        assertEquals(ResultCode.REMINDER_NOT_CANCELLABLE.getCode(), exception.getCode());
        verify(reminderMapper, never()).updateById(any(Reminder.class));
    }

    @Test
    @DisplayName("更新标题和触发时间会重新生成幂等键")
    void updateChangesFieldsAndRegeneratesIdempotentKey() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        reminder.setIdempotentKey("old-key");
        when(reminderMapper.selectById(1L)).thenReturn(reminder);
        ReminderUpdateDTO dto = new ReminderUpdateDTO();
        dto.setTitle("新标题");
        dto.setTriggerTime(FUTURE.plusHours(1));

        service.update(1L, dto);

        assertEquals("新标题", reminder.getTitle());
        assertEquals(FUTURE.plusHours(1), reminder.getTriggerTime());
        assertEquals(64, reminder.getIdempotentKey().length());
        verify(reminderMapper).updateById(reminder);
    }

    @Test
    @DisplayName("更新时所有字段都为空则不写库")
    void updateWithNoChangesDoesNothing() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        when(reminderMapper.selectById(1L)).thenReturn(reminder);

        service.update(1L, new ReminderUpdateDTO());

        verify(reminderMapper, never()).updateById(any(Reminder.class));
    }

    @Test
    @DisplayName("到期提醒发送成功后置为已发送并发布事件")
    void triggerDueReminderSuccess() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        reminder.setRetryCount(0);
        reminder.setContent("提醒内容");
        reminder.setTargetUserName("张三");
        when(reminderMapper.selectList(any())).thenReturn(List.of(reminder));
        when(toolDispatcher.dispatch(anyLong(), eq("message"), anyMap()))
                .thenReturn(ToolResult.ok("sent"));
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setCreatorId(7L);
        when(activityService.getById(10L)).thenReturn(activity);

        service.triggerDueReminders();

        assertEquals(1, reminder.getStatus());
        assertEquals(0, reminder.getRetryCount());
        verify(toolDispatcher).dispatch(eq(10L), eq("message"), anyMap());
        verify(eventPublisher).publish(eq(ActivityEventType.REMINDER_SENT), eq(7L), eq(10L),
                eq("提醒已发送：活动提醒"));
        verify(reminderMapper).updateById(reminder);
    }

    @Test
    @DisplayName("到期提醒发送失败后置为发送失败并累加重试次数")
    void triggerDueReminderFailureIncrementsRetryCount() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        reminder.setRetryCount(0);
        when(reminderMapper.selectList(any())).thenReturn(List.of(reminder));
        when(toolDispatcher.dispatch(anyLong(), eq("message"), anyMap()))
                .thenThrow(new BusinessException(ResultCode.TOOL_CALL_ERROR));

        service.triggerDueReminders();

        assertEquals(3, reminder.getStatus());
        assertEquals(1, reminder.getRetryCount());
        verify(reminderMapper).updateById(reminder);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("活动下的提醒列表按触发时间查询并转换为 VO")
    void listByActivityReturnsVOs() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        when(reminderMapper.selectList(any())).thenReturn(List.of(reminder));

        List<ReminderVO> list = service.listByActivity(10L);

        verify(activityService).checkAccess(10L);
        assertEquals(1, list.size());
        assertEquals(1L, list.get(0).getId());
    }

    @Test
    @DisplayName("查询发给当前用户的提醒列表")
    void listMineReturnsUserReminders() {
        when(reminderMapper.selectList(any())).thenReturn(List.of(reminder(1L, CURRENT_USER_ID, 0)));

        List<ReminderVO> list = service.listMine();

        assertEquals(1, list.size());
        assertEquals("活动提醒", list.get(0).getTitle());
    }

    @Test
    @DisplayName("更新不存在的提醒抛 NOT_FOUND")
    void updateMissingReminderThrowsNotFound() {
        when(reminderMapper.selectById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.update(99L, new ReminderUpdateDTO()));

        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("非目标用户更新提醒需要管理权限")
    void updateNonTargetChecksManagePermission() {
        Reminder reminder = reminder(1L, 2L, 0);
        reminder.setTargetUserId(2L);
        when(reminderMapper.selectById(1L)).thenReturn(reminder);
        ReminderUpdateDTO dto = new ReminderUpdateDTO();
        dto.setTitle("新标题");

        service.update(1L, dto);

        verify(activityService).checkManage(10L, "reminder:manage");
        assertEquals("新标题", reminder.getTitle());
    }

    @Test
    @DisplayName("非待触发提醒不允许修改")
    void updateNonPendingReminderIsRejected() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 1);
        when(reminderMapper.selectById(1L)).thenReturn(reminder);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.update(1L, new ReminderUpdateDTO()));

        assertEquals(ResultCode.REMINDER_NOT_CANCELLABLE.getCode(), exception.getCode());
        verify(reminderMapper, never()).updateById(any(Reminder.class));
    }

    @Test
    @DisplayName("创建提醒保留显式指定的目标用户")
    void createKeepsExplicitTargetUser() {
        ReminderCreateDTO dto = new ReminderCreateDTO();
        dto.setActivityId(10L);
        dto.setTargetUserId(2L);
        dto.setTitle("给成员");
        dto.setTriggerTime(FUTURE);

        service.create(dto);

        ArgumentCaptor<Reminder> captor = ArgumentCaptor.forClass(Reminder.class);
        verify(reminderMapper).insert(captor.capture());
        assertEquals(2L, captor.getValue().getTargetUserId());
    }

    @Test
    @DisplayName("取消不存在的提醒返回 NOT_FOUND")
    void cancelMissingReminderThrowsNotFound() {
        when(reminderMapper.selectById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.cancel(99L));

        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("目标用户为空的提醒需要活动管理权限才能取消")
    void cancelReminderWithoutTargetChecksManage() {
        Reminder reminder = reminder(1L, null, 0);
        when(reminderMapper.selectById(1L)).thenReturn(reminder);

        service.cancel(1L);

        verify(activityService).checkManage(10L, "reminder:manage");
        assertEquals(2, reminder.getStatus());
    }

    @Test
    @DisplayName("状态为空的提醒不可取消")
    void cancelReminderWithNullStatusIsRejected() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        reminder.setStatus(null);
        when(reminderMapper.selectById(1L)).thenReturn(reminder);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.cancel(1L));

        assertEquals(ResultCode.REMINDER_NOT_CANCELLABLE.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("只更新提醒内容也能重新生成幂等键")
    void updateContentOnlyRegeneratesKey() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        when(reminderMapper.selectById(1L)).thenReturn(reminder);
        ReminderUpdateDTO dto = new ReminderUpdateDTO();
        dto.setContent("新的提醒内容");

        service.update(1L, dto);

        assertEquals("新的提醒内容", reminder.getContent());
        verify(reminderMapper).updateById(reminder);
    }

    @Test
    @DisplayName("发送成功但活动不存在时仍更新提醒且不发布事件")
    void triggerSuccessWithoutActivitySkipsEvent() {
        Reminder reminder = reminder(1L, CURRENT_USER_ID, 0);
        reminder.setContent(null);
        reminder.setTargetUserName(null);
        when(reminderMapper.selectList(any())).thenReturn(List.of(reminder));
        when(toolDispatcher.dispatch(anyLong(), eq("message"), anyMap()))
                .thenReturn(ToolResult.ok("sent"));

        service.triggerDueReminders();

        assertEquals(1, reminder.getStatus());
        verify(reminderMapper).updateById(reminder);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    @DisplayName("没有到期提醒时不调用工具也不更新记录")
    void triggerEmptyDueListDoesNothing() {
        when(reminderMapper.selectList(any())).thenReturn(List.of());

        service.triggerDueReminders();

        verifyNoInteractions(toolDispatcher, eventPublisher);
        verify(reminderMapper, never()).updateById(any(Reminder.class));
    }

    private Reminder reminder(Long id, Long targetUserId, int status) {
        Reminder reminder = new Reminder();
        reminder.setId(id);
        reminder.setActivityId(10L);
        reminder.setTitle("活动提醒");
        reminder.setContent("活动提醒内容");
        reminder.setTargetUserId(targetUserId);
        reminder.setTriggerTime(FUTURE);
        reminder.setStatus(status);
        reminder.setRetryCount(0);
        return reminder;
    }
}
