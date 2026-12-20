package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.TaskAssignDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.mapper.TaskAssignmentMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.vo.MyTaskVO;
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
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：任务派发、完成权限与到期提醒。
 */
@ExtendWith(MockitoExtension.class)
class TaskServiceImplTest {

    private static final Long CURRENT_USER_ID = 1L;

    @Mock
    private ActivityEventPublisher eventPublisher;
    @Mock
    private MessageService messageService;
    @Mock
    private TaskAssignmentMapper taskAssignmentMapper;
    @Mock
    private ActivityService activityService;

    private TaskServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new TaskServiceImpl(eventPublisher, messageService);
        ReflectionTestUtils.setField(service, "baseMapper", taskAssignmentMapper);
        ReflectionTestUtils.setField(service, "activityService", activityService);
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), TaskAssignment.class);
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of("leader"), List.of("task:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("派发任务会校验管理权限、落库并清理详情缓存")
    void assignTaskChecksPermissionAndSaves() {
        TaskAssignDTO dto = new TaskAssignDTO();
        dto.setActivityId(10L);
        dto.setTitle("采购物资");
        dto.setAssigneeId(2L);
        doAnswer(invocation -> {
            TaskAssignment task = invocation.getArgument(0);
            task.setId(8L);
            return 1;
        }).when(taskAssignmentMapper).insert(any(TaskAssignment.class));

        Long id = service.assign(dto);

        assertEquals(8L, id);
        verify(activityService).checkManage(10L, "task:manage");
        verify(activityService).evictDetailCache(10L);
        ArgumentCaptor<TaskAssignment> captor = ArgumentCaptor.forClass(TaskAssignment.class);
        verify(taskAssignmentMapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getStatus());
        assertEquals("采购物资", captor.getValue().getTitle());
    }

    @Test
    @DisplayName("批量派发会为每条任务补 activityId 并只清理一次缓存")
    void batchAssignSavesEveryTask() {
        TaskAssignDTO first = new TaskAssignDTO();
        first.setTitle("任务一");
        TaskAssignDTO second = new TaskAssignDTO();
        second.setTitle("任务二");

        service.batchAssign(10L, List.of(first, second));

        verify(activityService).checkManage(10L, "task:manage");
        verify(taskAssignmentMapper, times(2)).insert(any(TaskAssignment.class));
        verify(activityService).evictDetailCache(10L);
        assertEquals(10L, first.getActivityId());
        assertEquals(10L, second.getActivityId());
    }

    @Test
    @DisplayName("任务不存在时完成操作抛 NOT_FOUND")
    void completeMissingTaskIsRejected() {
        when(taskAssignmentMapper.selectById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.complete(99L));

        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
        verifyNoInteractions(activityService, eventPublisher);
    }

    @Test
    @DisplayName("负责人完成任务后置为已完成并发布事件")
    void assigneeCanCompleteTask() {
        TaskAssignment task = task(1L, 10L, CURRENT_USER_ID);
        when(taskAssignmentMapper.selectById(1L)).thenReturn(task);
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setCreatorId(7L);
        when(activityService.getById(10L)).thenReturn(activity);

        service.complete(1L);

        assertEquals(2, task.getStatus());
        verify(taskAssignmentMapper).updateById(task);
        verify(activityService).evictDetailCache(10L);
        verify(eventPublisher).publish(eq(ActivityEventType.TASK_COMPLETED), eq(7L), eq(10L),
                eq("任务完成：测试任务"));
    }

    @Test
    @DisplayName("非负责人不能完成别人的任务")
    void nonAssigneeCannotCompleteTask() {
        TaskAssignment task = task(1L, 10L, 2L);
        when(taskAssignmentMapper.selectById(1L)).thenReturn(task);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.complete(1L));

        assertEquals(ResultCode.FORBIDDEN.getCode(), exception.getCode());
        verify(taskAssignmentMapper, never()).updateById(any(TaskAssignment.class));
    }

    @Test
    @DisplayName("未指定负责人的任务只能由活动创建人完成")
    void taskWithoutAssigneeChecksOwnership() {
        TaskAssignment task = task(1L, 10L, null);
        when(taskAssignmentMapper.selectById(1L)).thenReturn(task);

        service.complete(1L);

        verify(activityService).checkOwnership(10L);
        assertEquals(2, task.getStatus());
    }

    @Test
    @DisplayName("即将到期的任务会发送提醒并标记已提醒")
    void remindUpcomingDeadlineSendsMessage() {
        TaskAssignment task = task(1L, 10L, CURRENT_USER_ID);
        task.setDeadline(LocalDateTime.now().plusMinutes(30));
        when(taskAssignmentMapper.selectList(any())).thenReturn(List.of(task), List.of());
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTitle("元旦晚会");
        when(activityService.listByIds(any())).thenReturn(List.of(activity));

        int reminded = service.remindUpcomingDeadlines();

        assertEquals(1, reminded);
        assertEquals(1, task.getDeadlineReminded());
        verify(messageService).send(eq(CURRENT_USER_ID), eq("任务即将截止：测试任务"),
                contains("元旦晚会"), eq(10L), eq(MessageType.TASK_ASSIGNED));
        verify(taskAssignmentMapper).updateById(task);
    }

    @Test
    @DisplayName("已过期且未提醒的任务补发逾期提醒，不再使用即将截止文案")
    void remindOverdueTaskSendsOverdueMessage() {
        TaskAssignment task = task(2L, 10L, CURRENT_USER_ID);
        task.setDeadline(LocalDateTime.now().minusDays(1));
        // 第一次查询（即将到期）为空，第二次查询（已过期）命中
        when(taskAssignmentMapper.selectList(any())).thenReturn(List.of(), List.of(task));
        when(activityService.listByIds(any())).thenReturn(List.of());

        int reminded = service.remindUpcomingDeadlines();

        assertEquals(1, reminded);
        assertEquals(1, task.getDeadlineReminded());
        verify(messageService).send(eq(CURRENT_USER_ID), eq("任务已逾期：测试任务"),
                contains("已于"), eq(10L), eq(MessageType.TASK_ASSIGNED));
        verify(taskAssignmentMapper).updateById(task);
    }

    @Test
    @DisplayName("未指定负责人的任务只标记已提醒，不发送消息")
    void taskWithoutAssigneeOnlyMarksReminded() {
        TaskAssignment task = task(1L, 10L, null);
        task.setDeadline(LocalDateTime.now().plusMinutes(30));
        when(taskAssignmentMapper.selectList(any())).thenReturn(List.of(task), List.of());
        when(activityService.listByIds(any())).thenReturn(List.of());

        int reminded = service.remindUpcomingDeadlines();

        assertEquals(0, reminded);
        assertEquals(1, task.getDeadlineReminded());
        verify(messageService, never()).send(any(), any(), any(), any(), any());
        verify(taskAssignmentMapper).updateById(task);
    }

    @Test
    @DisplayName("提醒发送失败时不打已提醒标记，留给下一轮重试")
    void remindFailureDoesNotMarkReminded() {
        TaskAssignment task = task(1L, 10L, CURRENT_USER_ID);
        task.setDeadline(LocalDateTime.now().plusMinutes(30));
        when(taskAssignmentMapper.selectList(any())).thenReturn(List.of(task), List.of());
        when(activityService.listByIds(any())).thenReturn(List.of());
        doThrow(new RuntimeException("mail failed")).when(messageService)
                .send(any(), any(), any(), any(), any());

        int reminded = service.remindUpcomingDeadlines();

        assertEquals(0, reminded);
        verify(taskAssignmentMapper, never()).updateById(any(TaskAssignment.class));
    }

    @Test
    @DisplayName("按活动查询任务委托给 Mapper")
    void listByActivityReturnsMapperResult() {
        TaskAssignment task = task(1L, 10L, CURRENT_USER_ID);
        when(taskAssignmentMapper.selectList(any())).thenReturn(List.of(task));

        List<TaskAssignment> list = service.listByActivity(10L);

        assertEquals(List.of(task), list);
    }

    @Test
    @DisplayName("我的任务分页按负责人查询并补活动标题")
    void listMineEnrichesActivityTitle() {
        TaskAssignment task = task(1L, 10L, CURRENT_USER_ID);
        Page<TaskAssignment> page = new Page<>(1, 10);
        page.setRecords(List.of(task));
        page.setTotal(1);
        when(taskAssignmentMapper.selectPage(any(Page.class), any())).thenReturn(page);
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTitle("元旦晚会");
        when(activityService.listByIds(any())).thenReturn(List.of(activity));

        PageVO<MyTaskVO> result = service.listMine(0, new PageQuery());

        assertEquals(1L, result.getTotal().longValue());
        assertEquals("元旦晚会", result.getRecords().get(0).getActivityTitle());
        assertEquals("测试任务", result.getRecords().get(0).getTitle());
        verify(taskAssignmentMapper).selectPage(any(Page.class), any());
    }

    @Test
    @DisplayName("未完成且已过截止时间的任务展示为已逾期")
    void listMineShowsOverdueForExpiredUnfinishedTask() {
        TaskAssignment expired = task(1L, 10L, CURRENT_USER_ID);
        expired.setDeadline(LocalDateTime.now().minusHours(2));
        TaskAssignment finished = task(2L, 10L, CURRENT_USER_ID);
        finished.setStatus(2);
        finished.setDeadline(LocalDateTime.now().minusHours(2));
        Page<TaskAssignment> page = new Page<>(1, 10);
        page.setRecords(List.of(expired, finished));
        page.setTotal(2);
        when(taskAssignmentMapper.selectPage(any(Page.class), any())).thenReturn(page);
        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTitle("元旦晚会");
        when(activityService.listByIds(any())).thenReturn(List.of(activity));

        PageVO<MyTaskVO> result = service.listMine(null, new PageQuery());

        // 过期未完成 → 3；过期但已完成仍保持 2
        assertEquals(3, result.getRecords().get(0).getStatus());
        assertEquals(2, result.getRecords().get(1).getStatus());
    }

    private TaskAssignment task(Long id, Long activityId, Long assigneeId) {
        TaskAssignment task = new TaskAssignment();
        task.setId(id);
        task.setActivityId(activityId);
        task.setTitle("测试任务");
        task.setDescription("任务描述");
        task.setAssigneeId(assigneeId);
        task.setStatus(0);
        return task;
    }
}
