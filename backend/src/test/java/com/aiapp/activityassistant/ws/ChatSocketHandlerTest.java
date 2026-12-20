package com.aiapp.activityassistant.ws;

import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：聊天 WebSocket 的房间推送与 Redis 发布订阅。
 */
@ExtendWith(MockitoExtension.class)
class ChatSocketHandlerTest {

    @Mock
    private ObjectMapper objectMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ChatOfflineQueue chatOfflineQueue;
    @Mock
    private WebSocketSession firstSession;
    @Mock
    private WebSocketSession secondSession;
    @Mock
    private Message redisMessage;

    private ChatSocketHandler handler;

    @BeforeEach
    void setUp() {
        handler = new ChatSocketHandler(objectMapper, stringRedisTemplate, chatOfflineQueue);
        // 默认没有离线消息；需要补发场景的用例可单独覆盖该桩
        lenient().when(chatOfflineQueue.drain(any(), any())).thenReturn(List.of());
    }

    @Test
    @DisplayName("同活动的连接会收到消息，关闭后的连接不再接收")
    void pushesToOpenSessionsAndSkipsClosed() throws Exception {
        Map<String, Object> firstAttributes = new HashMap<>();
        firstAttributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, 10L);
        firstAttributes.put(ChatSocketHandler.ATTR_USER_ID, 1L);
        Map<String, Object> secondAttributes = new HashMap<>();
        secondAttributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, 10L);
        secondAttributes.put(ChatSocketHandler.ATTR_USER_ID, 2L);
        when(firstSession.getAttributes()).thenReturn(firstAttributes);
        when(secondSession.getAttributes()).thenReturn(secondAttributes);
        when(secondSession.isOpen()).thenReturn(true);

        handler.afterConnectionEstablished(firstSession);
        handler.afterConnectionEstablished(secondSession);
        handler.afterConnectionClosed(firstSession, CloseStatus.NORMAL);

        when(redisMessage.getChannel()).thenReturn(
                "activity:chat:channel:10".getBytes(StandardCharsets.UTF_8));
        when(redisMessage.getBody()).thenReturn("{\"content\":\"hi\"}".getBytes(StandardCharsets.UTF_8));
        handler.onMessage(redisMessage, null);

        verify(secondSession).sendMessage(new TextMessage("{\"type\":\"ready\"}"));
        verify(secondSession).sendMessage(new TextMessage("{\"content\":\"hi\"}"));
        verify(firstSession).sendMessage(new TextMessage("{\"type\":\"ready\"}"));
        verify(firstSession, never()).sendMessage(new TextMessage("{\"content\":\"hi\"}"));
    }

    @Test
    @DisplayName("广播会把消息序列化后发布到对应活动频道")
    void broadcastPublishesToRedisChannel() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenReturn("{\"content\":\"hi\"}");

        handler.broadcast(10L, new ChatMessageVO());

        verify(stringRedisTemplate).convertAndSend("activity:chat:channel:10", "{\"content\":\"hi\"}");
    }

    @Test
    @DisplayName("非法频道名不会触发推送，序列化失败也不会抛出")
    void invalidChannelAndSerializationFailureAreTolerated() throws Exception {
        when(redisMessage.getChannel()).thenReturn(
                "activity:chat:channel:bad".getBytes(StandardCharsets.UTF_8));
        handler.onMessage(redisMessage, null);

        when(objectMapper.writeValueAsString(any()))
                .thenThrow(new com.fasterxml.jackson.core.JsonProcessingException("bad json") { });
        handler.broadcast(10L, new ChatMessageVO());

        verify(stringRedisTemplate, never()).convertAndSend(eq("activity:chat:channel:10"), any());
    }

    @Test
    @DisplayName("未知房间的连接关闭和消息推送都是安全的空操作")
    void unknownRoomCloseAndPushAreIgnored() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, 99L);
        when(firstSession.getAttributes()).thenReturn(attributes);
        handler.afterConnectionClosed(firstSession, CloseStatus.NORMAL);
        when(redisMessage.getChannel()).thenReturn(
                "activity:chat:channel:99".getBytes(StandardCharsets.UTF_8));
        when(redisMessage.getBody()).thenReturn("{}".getBytes(StandardCharsets.UTF_8));

        handler.onMessage(redisMessage, null);

        verify(firstSession, never()).sendMessage(any(TextMessage.class));
    }

    @Test
    @DisplayName("推送时剔除已关闭连接，最后一条连接关闭后移除空房间")
    void closedSessionsAndEmptyRoomsAreRemoved() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, 10L);
        when(firstSession.getAttributes()).thenReturn(attributes);
        when(firstSession.isOpen()).thenReturn(false);
        handler.afterConnectionEstablished(firstSession);
        // 连接建立时会先发就绪帧，这里只关心后续推送是否被跳过
        clearInvocations(firstSession);
        when(redisMessage.getChannel()).thenReturn(
                "activity:chat:channel:10".getBytes(StandardCharsets.UTF_8));
        when(redisMessage.getBody()).thenReturn("{}".getBytes(StandardCharsets.UTF_8));

        handler.onMessage(redisMessage, null);
        handler.afterConnectionClosed(firstSession, CloseStatus.NORMAL);

        verify(firstSession, never()).sendMessage(any(TextMessage.class));
    }

    @Test
    @DisplayName("单条连接发送失败不会中断其他连接的推送")
    void sendFailureIsSwallowed() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, 10L);
        attributes.put(ChatSocketHandler.ATTR_USER_ID, 1L);
        when(firstSession.getAttributes()).thenReturn(attributes);
        when(firstSession.isOpen()).thenReturn(true);
        doThrow(new IOException("connection reset")).when(firstSession).sendMessage(any(TextMessage.class));
        handler.afterConnectionEstablished(firstSession);
        // 忽略连接建立时的就绪帧，只统计消息推送的发送次数
        clearInvocations(firstSession);
        when(redisMessage.getChannel()).thenReturn(
                "activity:chat:channel:10".getBytes(StandardCharsets.UTF_8));
        when(redisMessage.getBody()).thenReturn("{}".getBytes(StandardCharsets.UTF_8));

        handler.onMessage(redisMessage, null);

        verify(firstSession).sendMessage(any(TextMessage.class));
    }

    @Test
    @DisplayName("连接建立时补发离线队列中的消息")
    void deliversOfflineMessagesOnConnect() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, 10L);
        attributes.put(ChatSocketHandler.ATTR_USER_ID, 2L);
        when(secondSession.getAttributes()).thenReturn(attributes);
        ChatMessageVO pending = new ChatMessageVO();
        pending.setContent("离线消息");
        when(chatOfflineQueue.drain(10L, 2L)).thenReturn(List.of(pending));
        when(objectMapper.writeValueAsString(pending)).thenReturn("{\"content\":\"离线消息\"}");

        handler.afterConnectionEstablished(secondSession);

        verify(chatOfflineQueue).markOnline(10L, 2L);
        verify(secondSession).sendMessage(new TextMessage("{\"content\":\"离线消息\"}"));
    }

    @Test
    @DisplayName("连接建立后发送就绪帧，供客户端识别假连接")
    void sendsReadyFrameOnConnect() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, 10L);
        attributes.put(ChatSocketHandler.ATTR_USER_ID, 2L);
        when(secondSession.getAttributes()).thenReturn(attributes);

        handler.afterConnectionEstablished(secondSession);

        verify(secondSession).sendMessage(new TextMessage("{\"type\":\"ready\"}"));
    }

    @Test
    @DisplayName("收到心跳会续期在线标记并回 pong")
    void heartbeatRefreshesOnlineStateAndRepliesPong() throws Exception {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, 10L);
        attributes.put(ChatSocketHandler.ATTR_USER_ID, 2L);
        when(secondSession.getAttributes()).thenReturn(attributes);
        when(objectMapper.readTree("{\"type\":\"ping\"}"))
                .thenReturn(JsonNodeFactory.instance.objectNode().put("type", "ping"));

        handler.handleTextMessage(secondSession, new TextMessage("{\"type\":\"ping\"}"));

        verify(chatOfflineQueue).markOnline(10L, 2L);
        verify(secondSession).sendMessage(new TextMessage("{\"type\":\"pong\"}"));
    }
}
