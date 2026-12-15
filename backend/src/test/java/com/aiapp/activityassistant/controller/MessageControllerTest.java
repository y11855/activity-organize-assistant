package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.controller.MessageController;
import com.aiapp.activityassistant.service.MessageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;

/**
 * 单元测试：站内消息控制器委托。
 */
@ExtendWith(MockitoExtension.class)
class MessageControllerTest {

    @Mock
    private MessageService messageService;

    private MessageController controller;

    @BeforeEach
    void setUp() {
        controller = new MessageController(messageService);
    }

    @Test
    @DisplayName("列表、未读数与已读标记接口均委托 MessageService")
    void messageEndpointsDelegate() {
        controller.listMine();
        controller.unreadCount();
        controller.markRead(1L);
        controller.markAllRead();

        verify(messageService).listMine();
        verify(messageService).unreadCount();
        verify(messageService).markRead(1L);
        verify(messageService).markAllRead();
    }
}
