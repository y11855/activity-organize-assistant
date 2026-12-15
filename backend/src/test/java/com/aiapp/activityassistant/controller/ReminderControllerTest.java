package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.dto.ReminderCreateDTO;
import com.aiapp.activityassistant.dto.ReminderUpdateDTO;
import com.aiapp.activityassistant.service.ReminderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;

/**
 * 单元测试：提醒控制器委托。
 */
@ExtendWith(MockitoExtension.class)
class ReminderControllerTest {

    @Mock
    private ReminderService reminderService;

    private ReminderController controller;

    @BeforeEach
    void setUp() {
        controller = new ReminderController(reminderService);
    }

    @Test
    @DisplayName("创建、取消、更新与查询接口均委托 ReminderService")
    void reminderEndpointsDelegate() {
        ReminderCreateDTO create = new ReminderCreateDTO();
        ReminderUpdateDTO update = new ReminderUpdateDTO();

        controller.create(create);
        controller.cancel(1L);
        controller.update(1L, update);
        controller.listByActivity(10L);
        controller.listMine();

        verify(reminderService).create(create);
        verify(reminderService).cancel(1L);
        verify(reminderService).update(1L, update);
        verify(reminderService).listByActivity(10L);
        verify(reminderService).listMine();
    }
}
