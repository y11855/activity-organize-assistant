package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.dto.ChatMessageDTO;
import com.aiapp.activityassistant.service.ChatService;
import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.aiapp.activityassistant.ws.ChatSocketHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.multipart.MultipartFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：群聊控制器委托与广播。
 */
@ExtendWith(MockitoExtension.class)
class ChatControllerTest {

    @Mock
    private ChatService chatService;
    @Mock
    private ChatSocketHandler chatSocketHandler;

    private ChatController controller;

    @BeforeEach
    void setUp() {
        controller = new ChatController(chatService, chatSocketHandler);
    }

    @Test
    @DisplayName("历史、发送、媒体上传与票据接口均正确委托")
    void chatEndpointsDelegate() {
        ChatMessageDTO dto = new ChatMessageDTO();
        ChatMessageVO message = new ChatMessageVO();
        MultipartFile file = mock(MultipartFile.class);
        when(chatService.send(10L, dto)).thenReturn(message);
        when(chatService.createWsTicket(10L)).thenReturn("ticket-1");

        controller.list(10L, 50);
        controller.send(10L, dto);
        controller.uploadMedia(10L, "image", file);
        assertEquals("ticket-1", controller.wsTicket(10L).getData().get("ticket"));

        verify(chatService).list(10L, 50);
        verify(chatSocketHandler).broadcast(10L, message);
        verify(chatService).uploadMedia(10L, "image", file);
    }
}
