package com.aiapp.activityassistant.ws;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.RbacService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：WebSocket 握手票据、活动权限拦截与线程上下文清理。
 */
@ExtendWith(MockitoExtension.class)
class ChatHandshakeInterceptorTest {

    @Mock
    private ChatWsTicketService chatWsTicketService;
    @Mock
    private ActivityService activityService;
    @Mock
    private RbacService rbacService;
    @Mock
    private ServerHttpRequest request;
    @Mock
    private ServerHttpResponse response;
    @Mock
    private WebSocketHandler wsHandler;

    private ChatHandshakeInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new ChatHandshakeInterceptor(chatWsTicketService, activityService, rbacService);
        UserContext.clear();
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("没有票据时返回 401 并拒绝握手")
    void missingTicketReturnsUnauthorized() {
        when(request.getURI()).thenReturn(URI.create("ws://localhost/api/ws/chat?ticket=abc"));
        when(chatWsTicketService.consume("abc")).thenReturn(null);

        boolean allowed = interceptor.beforeHandshake(request, response, wsHandler, new HashMap<>());

        assertFalse(allowed);
        verify(response).setStatusCode(HttpStatus.UNAUTHORIZED);
        verify(activityService, never()).checkAccess(any());
    }

    @Test
    @DisplayName("有效票据且有权访问时写入活动与用户属性")
    void validTicketWritesAttributes() {
        when(request.getURI()).thenReturn(URI.create("ws://localhost/api/ws/chat?ticket=abc"));
        when(chatWsTicketService.consume("abc"))
                .thenReturn(new ChatWsTicketService.Ticket(1L, 10L));
        when(rbacService.listPermissionCodes(1L)).thenReturn(List.of("activity:view"));
        Map<String, Object> attributes = new HashMap<>();

        boolean allowed = interceptor.beforeHandshake(request, response, wsHandler, attributes);

        assertTrue(allowed);
        assertEquals(10L, attributes.get(ChatSocketHandler.ATTR_ACTIVITY_ID));
        assertEquals(1L, attributes.get(ChatSocketHandler.ATTR_USER_ID));
        verify(activityService).checkAccess(10L);
        assertNull(UserContext.getCurrentUserIdOrNull());
    }

    @Test
    @DisplayName("无活动访问权限时返回 403 并清理上下文")
    void forbiddenActivityReturnsForbidden() {
        when(request.getURI()).thenReturn(URI.create("ws://localhost/api/ws/chat?ticket=abc"));
        when(chatWsTicketService.consume("abc"))
                .thenReturn(new ChatWsTicketService.Ticket(1L, 10L));
        when(rbacService.listPermissionCodes(1L)).thenReturn(List.of("activity:view"));
        doThrow(new BusinessException(ResultCode.FORBIDDEN)).when(activityService).checkAccess(10L);

        boolean allowed = interceptor.beforeHandshake(request, response, wsHandler, new HashMap<>());

        assertFalse(allowed);
        verify(response).setStatusCode(HttpStatus.FORBIDDEN);
        assertNull(UserContext.getCurrentUserIdOrNull());
    }

    @Test
    @DisplayName("握手完成回调为空实现，不抛异常")
    void afterHandshakeIsNoop() {
        interceptor.afterHandshake(request, response, wsHandler, null);

        verify(activityService, never()).checkAccess(any());
    }
}
