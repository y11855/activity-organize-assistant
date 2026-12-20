package com.aiapp.activityassistant.ws;

import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 聊天 WebSocket 处理器：按活动分组（房间）推送消息，并负责心跳与离线补发。
 *
 * 广播走 Redis 发布订阅，而不是直接遍历本机连接：
 * Nginx 后面可能有多个后端实例，消息发布到 Redis 频道后，
 * 每个实例只推送自己持有的连接，保证多实例下也能收到。
 *
 * 心跳协议：客户端每 25 秒发送 {"type":"ping"}，服务端回 {"type":"pong"}，
 * 同时续期 Redis 中的在线标记；长时间没心跳的连接会被判定离线，
 * 期间的消息进入该成员的离线队列，下次连接时一次性补发。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatSocketHandler extends TextWebSocketHandler implements MessageListener {

    public static final String ATTR_ACTIVITY_ID = "activityId";
    public static final String ATTR_USER_ID = "userId";

    /** 每个活动一个频道：activity:chat:channel:{activityId} */
    public static final String CHANNEL_PREFIX = "activity:chat:channel:";

    /** 心跳应答帧：字段与聊天消息区分开，前端据此只刷新时间戳、不渲染气泡 */
    private static final String PONG_FRAME = "{\"type\":\"pong\"}";
    /** 就绪帧：客户端收到后才认为连接真实可用，用于识别 HTTP 200 伪装升级的假连接 */
    private static final String READY_FRAME = "{\"type\":\"ready\"}";

    private final ObjectMapper objectMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final ChatOfflineQueue chatOfflineQueue;

    /** 活动 ID → 该实例上的在线连接 */
    private final Map<Long, Set<WebSocketSession>> rooms = new ConcurrentHashMap<>();

    /**
     * 连接建立后把会话加入活动对应的房间，并补发离线期间的消息。
     *
     * 顺序很重要：先加入房间、再标记在线、最后补发。
     * 这样补发过程中新产生的消息会走实时广播（连接已在房间内），
     * 不会被重复放进离线队列。
     */
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        Long activityId = activityId(session);
        Long userId = userId(session);
        Set<WebSocketSession> sessions = rooms.computeIfAbsent(activityId, k -> new CopyOnWriteArraySet<>());
        sessions.add(session);
        chatOfflineQueue.markOnline(activityId, userId);
        // 先发就绪帧：代理返回 HTTP 200 伪装升级时客户端收不到该帧，会主动断开重连
        try {
            send(session, READY_FRAME);
        } catch (IOException e) {
            log.warn("[聊天] 就绪帧发送失败 activityId={}, userId={}", activityId, userId, e);
        }
        deliverOffline(session, activityId, userId);
        log.info("[聊天] 连接建立 activityId={}, userId={}, 本机在线 {} 人",
                activityId, userId, sessions.size());
    }

    /**
     * 连接关闭后从房间移除会话并标记离线，房间无人时一并清理，避免连接集合无限增长。
     */
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Long activityId = activityId(session);
        Long userId = userId(session);
        Set<WebSocketSession> sessions = rooms.get(activityId);
        if (sessions != null) {
            sessions.remove(session);
            if (sessions.isEmpty()) {
                rooms.remove(activityId);
            }
        }
        // 标记离线后，该成员的新消息会写入离线队列，下次连接时补发
        chatOfflineQueue.markOffline(activityId, userId);
    }

    /**
     * 处理客户端心跳：续期在线标记并回 pong。
     *
     * 非心跳文本（当前协议没有上行业务消息）直接忽略，避免误触发业务逻辑。
     */
    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) {
        if (!isPing(message.getPayload())) {
            return;
        }
        Long activityId = activityId(session);
        Long userId = userId(session);
        // 心跳兼作在线续期：收到 ping 说明连接仍然可用
        chatOfflineQueue.markOnline(activityId, userId);
        try {
            send(session, PONG_FRAME);
        } catch (IOException e) {
            log.warn("[聊天] 心跳应答失败 activityId={}, sessionId={}", activityId, session.getId(), e);
        }
    }

    /** 发布消息到 Redis 频道，由各实例的 {@link #onMessage} 推送给自己的连接 */
    public void broadcast(Long activityId, ChatMessageVO message) {
        try {
            stringRedisTemplate.convertAndSend(CHANNEL_PREFIX + activityId,
                    objectMapper.writeValueAsString(message));
        } catch (IOException e) {
            log.warn("[聊天] 消息序列化失败 activityId={}", activityId, e);
        }
    }

    /** 收到本实例订阅的频道消息：推给本机该活动的所有在线连接 */
    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        Long activityId = parseActivityId(channel);
        if (activityId != null) {
            sendToRoom(activityId, new String(message.getBody(), StandardCharsets.UTF_8));
        }
    }

    /** 遍历本机房间的在线连接推送文本消息，顺带剔除已关闭的会话 */
    private void sendToRoom(Long activityId, String json) {
        Set<WebSocketSession> sessions = rooms.get(activityId);
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        for (WebSocketSession session : sessions) {
            if (!session.isOpen()) {
                sessions.remove(session);
                continue;
            }
            try {
                send(session, json);
            } catch (IOException e) {
                log.warn("[聊天] 推送失败 activityId={}, sessionId={}", activityId, session.getId(), e);
            }
        }
    }

    /**
     * 把离线队列中的消息按发送顺序直接补发给当前连接。
     *
     * 队列取出即删除，因此即使补发过程中连接再次断开，也不会重复补发；
     * 前端按消息 ID 去重，与随后拉取的历史消息重叠也不会出现重复气泡。
     */
    private void deliverOffline(WebSocketSession session, Long activityId, Long userId) {
        List<ChatMessageVO> pending = chatOfflineQueue.drain(activityId, userId);
        for (ChatMessageVO message : pending) {
            try {
                send(session, objectMapper.writeValueAsString(message));
            } catch (Exception e) {
                log.warn("[聊天] 离线消息补发失败 activityId={}, userId={}", activityId, userId, e);
                return;
            }
        }
        if (!pending.isEmpty()) {
            log.info("[聊天] 离线消息补发完成 activityId={}, userId={}, count={}",
                    activityId, userId, pending.size());
        }
    }

    /**
     * 单条发送：同一连接可能被多个线程同时写，串行化避免并发写异常。
     */
    private void send(WebSocketSession session, String json) throws IOException {
        synchronized (session) {
            session.sendMessage(new TextMessage(json));
        }
    }

    /** 判断心跳帧：只认 {"type":"ping"}，解析失败按普通文本忽略 */
    private boolean isPing(String payload) {
        try {
            return "ping".equals(objectMapper.readTree(payload).path("type").asText());
        } catch (Exception e) {
            return false;
        }
    }

    private Long parseActivityId(String channel) {
        try {
            return Long.valueOf(channel.substring(CHANNEL_PREFIX.length()));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Long activityId(WebSocketSession session) {
        return (Long) session.getAttributes().get(ATTR_ACTIVITY_ID);
    }

    private Long userId(WebSocketSession session) {
        return (Long) session.getAttributes().get(ATTR_USER_ID);
    }
}
