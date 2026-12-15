package com.aiapp.activityassistant.config;

import com.aiapp.activityassistant.ws.ChatHandshakeInterceptor;
import com.aiapp.activityassistant.ws.ChatSocketHandler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：WebSocket 端点注册与 Redis 聊天频道订阅。
 */
class WebSocketConfigTest {

    @Test
    @DisplayName("注册 /ws/chat 端点、握手拦截器并允许全部来源模式")
    void registersChatEndpoint() {
        ChatSocketHandler handler = mock(ChatSocketHandler.class);
        ChatHandshakeInterceptor interceptor = mock(ChatHandshakeInterceptor.class);
        WebSocketConfig config = new WebSocketConfig(handler, interceptor,
                mock(RedisConnectionFactory.class));
        WebSocketHandlerRegistry registry = mock(WebSocketHandlerRegistry.class);
        WebSocketHandlerRegistration registration = mock(WebSocketHandlerRegistration.class);
        when(registry.addHandler(handler, "/ws/chat")).thenReturn(registration);
        when(registration.addInterceptors(interceptor)).thenReturn(registration);
        when(registration.setAllowedOriginPatterns("*")).thenReturn(registration);

        config.registerWebSocketHandlers(registry);

        verify(registration).setAllowedOriginPatterns("*");
    }

    @Test
    @DisplayName("创建 Redis 消息监听容器")
    void createsRedisListenerContainer() {
        WebSocketConfig config = new WebSocketConfig(mock(ChatSocketHandler.class),
                mock(ChatHandshakeInterceptor.class), mock(RedisConnectionFactory.class));

        RedisMessageListenerContainer container = config.chatMessageListenerContainer();

        assertNotNull(container);
    }
}
