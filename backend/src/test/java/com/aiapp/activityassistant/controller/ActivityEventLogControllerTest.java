package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.dto.ActivityEventLogSaveDTO;
import com.aiapp.activityassistant.service.ActivityEventLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：活动事件日志控制器委托。
 */
@ExtendWith(MockitoExtension.class)
class ActivityEventLogControllerTest {

    @Mock
    private ActivityEventLogService eventLogService;

    private ActivityEventLogController controller;

    @BeforeEach
    void setUp() {
        controller = new ActivityEventLogController(eventLogService);
    }

    @Test
    @DisplayName("新增、查询与删除事件日志均委托服务")
    void eventLogEndpointsDelegate() {
        ActivityEventLogSaveDTO dto = new ActivityEventLogSaveDTO();
        when(eventLogService.add(10L, dto)).thenReturn(5L);

        assertEquals(5L, controller.add(10L, dto).getData());
        controller.list(10L, 2);
        controller.delete(10L, 5L);

        verify(eventLogService).listByActivity(10L, 2);
        verify(eventLogService).delete(10L, 5L);
    }
}
