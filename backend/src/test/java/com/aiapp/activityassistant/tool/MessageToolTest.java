package com.aiapp.activityassistant.tool;

import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.service.MessageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 单元测试：消息工具的站内信发送与参数宽松转换。
 */
@ExtendWith(MockitoExtension.class)
class MessageToolTest {

    @Mock
    private MessageService messageService;

    private MessageTool tool;

    @BeforeEach
    void setUp() {
        tool = new MessageTool(messageService);
    }

    @Test
    @DisplayName("缺少目标用户时返回失败结果")
    void missingTargetFails() {
        ToolResult result = tool.execute(Map.of(
                "title", "活动提醒",
                "content", "下午三点开始"));

        assertFalse(result.isSuccess());
        assertEquals("目标用户 ID 缺失", result.getErrorMessage());
        verifyNoInteractions(messageService);
    }

    @Test
    @DisplayName("目标用户 ID 无法转换时返回失败结果")
    void invalidTargetFails() {
        ToolResult result = tool.execute(Map.of(
                "targetUserId", "not-a-number",
                "title", "活动提醒",
                "content", "下午三点开始"));

        assertFalse(result.isSuccess());
        verifyNoInteractions(messageService);
    }

    @Test
    @DisplayName("发送成功会加【提醒】前缀并返回接收人与标题")
    void sendsReminderMessage() {
        ToolResult result = tool.execute(Map.of(
                "targetUserId", 2L,
                "targetUserName", "张三",
                "title", "活动提醒",
                "content", "下午三点开始",
                "activityId", "10"));

        assertTrue(result.isSuccess());
        verify(messageService).send(eq(2L), eq("【提醒】活动提醒"), eq("下午三点开始"),
                eq(10L), eq(MessageType.REMINDER));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) result.getData();
        assertEquals("张三", data.get("sentTo"));
        assertEquals("活动提醒", data.get("title"));
    }
}
