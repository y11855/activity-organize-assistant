package com.aiapp.activityassistant.ws;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.RbacService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;

/**
 * WebSocket 握手鉴权：浏览器无法自定义 Header，改用一次性票据做握手凭据。
 * 连接地址：ws://host/api/ws/chat?ticket=xxx
 *
 * 票据由 {@link com.aiapp.activityassistant.controller.ChatController} 在登录态下签发，
 * 60 秒内一次性有效——连接 URL 里不再出现可长期复用的登录令牌。
 * 鉴权失败直接以 HTTP 状态码拒绝握手：票据无效返回 401，
 * 无活动访问权限返回 403，客户端据此区分「需要重新登录」与「无权进入该群聊」。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatHandshakeInterceptor implements HandshakeInterceptor {

    private final ChatWsTicketService chatWsTicketService;
    private final ActivityService activityService;
    private final RbacService rbacService;

    /**
     * 握手前完成票据消费、活动访问权限判断。
     *
     * 权限校验复用了活动详情的数据权限，通过临时写入 {@link UserContext} 在非请求线程中
     * 构造登录态，校验结束后无论成功失败都清理线程上下文，避免残留污染后续操作；
     * 校验通过后把活动与用户标识写入会话属性，供后续推送时定位房间。
     *
     * @param request 握手请求，查询参数中携带一次性票据
     * @param response 握手响应，鉴权失败时设置对应状态码
     * @param wsHandler 目标处理器
     * @param attributes 会话属性容器
     * @return 是否允许建立连接
     */
    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
            WebSocketHandler wsHandler, Map<String, Object> attributes) {
        MultiValueMap<String, String> params = UriComponentsBuilder.fromUri(request.getURI())
                .build().getQueryParams();

        ChatWsTicketService.Ticket ticket = chatWsTicketService.consume(params.getFirst("ticket"));
        if (ticket == null) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        Long userId = ticket.userId();
        Long activityId = ticket.activityId();

        // 复用活动详情的数据权限：创建人、参与成员或有管理权限的人才能加入聊天
        UserContext.setCurrentUser(userId, null, rbacService.listPermissionCodes(userId));
        try {
            activityService.checkAccess(activityId);
        } catch (Exception e) {
            log.warn("[聊天] 无权加入 activityId={}, userId={}", activityId, userId);
            response.setStatusCode(HttpStatus.FORBIDDEN);
            return false;
        } finally {
            UserContext.clear();
        }

        attributes.put(ChatSocketHandler.ATTR_ACTIVITY_ID, activityId);
        attributes.put(ChatSocketHandler.ATTR_USER_ID, userId);
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
            WebSocketHandler wsHandler, Exception exception) {
    }
}
