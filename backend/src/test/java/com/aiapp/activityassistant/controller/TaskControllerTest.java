package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.dto.TaskAssignDTO;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.service.TaskService;
import com.aiapp.activityassistant.vo.MyTaskVO;
import com.aiapp.activityassistant.vo.TaskVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：任务控制器接口委托与任务列表映射。
 */
@ExtendWith(MockitoExtension.class)
class TaskControllerTest {

    @Mock
    private TaskService taskService;

    private TaskController controller;

    @BeforeEach
    void setUp() {
        controller = new TaskController(taskService);
    }

    @Test
    @DisplayName("任务派发、完成与查询接口均委托 TaskService")
    void taskEndpointsDelegate() {
        TaskAssignDTO dto = new TaskAssignDTO();
        dto.setTitle("采购");
        TaskAssignment assignment = new TaskAssignment();
        assignment.setTitle("采购");
        PageQuery query = new PageQuery();
        PageVO<MyTaskVO> page = PageVO.of(List.of(), 0L, 1L, 10L);
        when(taskService.assign(dto)).thenReturn(1L);
        when(taskService.listByActivity(10L)).thenReturn(List.of(assignment));
        when(taskService.listMine(0, query)).thenReturn(page);

        assertEquals(1L, controller.assign(dto).getData());
        controller.batchAssign(10L, List.of(dto));
        controller.complete(1L);
        List<TaskVO> list = controller.listByActivity(10L).getData();
        assertEquals(1, list.size());
        assertEquals("采购", list.get(0).getTitle());
        assertEquals(0L, controller.listMine(0, query).getData().getTotal().longValue());

        verify(taskService).assign(dto);
        verify(taskService).batchAssign(10L, List.of(dto));
        verify(taskService).complete(1L);
        verify(taskService).listByActivity(10L);
        verify(taskService).listMine(0, query);
    }
}
