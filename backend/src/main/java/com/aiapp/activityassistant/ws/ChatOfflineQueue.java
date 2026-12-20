package com.aiapp.activityassistant.ws;

import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 聊天在线状态与离线消息队列（Redis 实现）。
 *
 * 在线状态用「带过期时间的 key」表示：连接建立和每次心跳都会续期，
 * 进程崩溃、断网或关闭页面后 key 自动过期，不会被长期误判为在线。
 * 不在线成员的消息写入其个人的待收队列，下次建立连接时由
 * {@link ChatSocketHandler} 逐条取出补发，取出即删除，避免重复投递；
 * 队列长度与过期时间与聊天历史保持一致，防止无限增长。
 *
 * 所有 Redis 操作都只服务于「送达体验」，读写失败降级为只记日志，
 * 不影响消息本身的发送与历史写入。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatOfflineQueue {

    /** 在线标记键：activity:chat:online:{activityId}:{userId}，带 TTL 自动过期 */
    private static final String ONLINE_KEY_PREFIX = "activity:chat:online:";
    /** 离线队列键：activity:chat:offline:{activityId}:{userId} */
    private static final String QUEUE_KEY_PREFIX = "activity:chat:offline:";
    /** 在线标记有效期：前端每 25 秒心跳续期一次，留足网络抖动余量 */
    private static final Duration ONLINE_TTL = Duration.ofSeconds(120);
    /** 每个成员最多缓存的离线消息条数，超出时丢弃最旧的 */
    private static final int MAX_QUEUE_SIZE = 50;
    /** 离线消息过期时间：与聊天历史一致，7 天后自动清理 */
    private static final Duration QUEUE_TTL = Duration.ofDays(7);

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 标记用户在线并刷新过期时间。
     *
     * 连接建立时调用一次，之后每次收到心跳都续期，因此只有「真正活着」的连接才算在线。
     */
    // 标记用户在线并刷新过期时间
    public void markOnline(Long activityId, Long userId) {
        if (activityId == null || userId == null) {
            return;
        }
        try {
            stringRedisTemplate.opsForValue().set(onlineKey(activityId, userId), "1", ONLINE_TTL);
        } catch (Exception e) {
            log.warn("[聊天] 在线状态写入失败 activityId={}, userId={}", activityId, userId, e);
        }
    }

    /**
     * 标记用户离线：连接关闭时主动删除在线标记，让消息立即进入离线队列。
     */
    public void markOffline(Long activityId, Long userId) {
        if (activityId == null || userId == null) {
            return;
        }
        try {
            stringRedisTemplate.delete(onlineKey(activityId, userId));
        } catch (Exception e) {
            log.warn("[聊天] 在线状态清理失败 activityId={}, userId={}", activityId, userId, e);
        }
    }

    /**
     * 判断用户当前是否在线；Redis 异常时按离线处理，宁可多存一条补发消息，也不丢消息。
     */
    public boolean isOnline(Long activityId, Long userId) {
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.hasKey(onlineKey(activityId, userId)));
        } catch (Exception e) {
            log.warn("[聊天] 在线状态读取失败 activityId={}, userId={}", activityId, userId, e);
            return false;
        }
    }

    /**
     * 给不在线的成员写入离线队列，同一份消息只序列化一次。
     *
     * 发送人自己不需要补发；在线成员由 Redis 频道实时推送，这里直接跳过。
     *
     * @param activityId 活动 ID
     * @param memberIds  活动全部成员（含发送人）
     * @param senderId   发送人 ID
     * @param message    已保存到聊天历史的消息
     */
    public void enqueueOffline(Long activityId, List<Long> memberIds, Long senderId, ChatMessageVO message) {
        // 过滤空参数
        if (memberIds == null || memberIds.isEmpty()) {
            return;
        }
        String payload;
        // 序列化消息
        try {
            payload = objectMapper.writeValueAsString(message);
        } catch (Exception e) {
            log.warn("[聊天] 离线消息序列化失败 activityId={}", activityId, e);
            return;
        }
        // 过滤发送人和在线成员
        for (Long memberId : memberIds) {
            if (memberId == null || memberId.equals(senderId) || isOnline(activityId, memberId)) {
                continue;
            }
            // 写入离线队列
            try {
                String key = queueKey(activityId, memberId);
                // 新消息入队到表头并裁剪长度，保证队列只保留最近 MAX_QUEUE_SIZE 条
                stringRedisTemplate.opsForList().leftPush(key, payload);
                stringRedisTemplate.opsForList().trim(key, 0, MAX_QUEUE_SIZE - 1L);
                stringRedisTemplate.expire(key, QUEUE_TTL);
            } catch (Exception e) {
                log.warn("[聊天] 离线消息写入失败 activityId={}, userId={}", activityId, memberId, e);
            }
        }
    }

    /**
     * 取出并删除该成员的全部离线消息，按发送先后顺序返回。
     *
     * 入队用 leftPush、出队用 rightPop，构成先进先出；每条消息取出即删除，
     * 即使同一账号在多台设备上同时连接，同一条消息也只会被其中一台取到。
     */
    public List<ChatMessageVO> drain(Long activityId, Long userId) {
        List<ChatMessageVO> messages = new ArrayList<>();
        if (activityId == null || userId == null) {
            return messages;
        }
        String key = queueKey(activityId, userId);
        try {
            for (int i = 0; i < MAX_QUEUE_SIZE; i++) {
                String row = stringRedisTemplate.opsForList().rightPop(key);
                if (row == null) {
                    break;
                }
                try {
                    messages.add(objectMapper.readValue(row, ChatMessageVO.class));
                } catch (Exception e) {
                    // 单条脏数据（如旧版本格式）直接跳过，不影响其余消息补发
                    log.warn("[聊天] 离线消息解析失败 activityId={}, userId={}", activityId, userId, e);
                }
            }
        } catch (Exception e) {
            log.warn("[聊天] 离线消息读取失败 activityId={}, userId={}", activityId, userId, e);
        }
        return messages;
    }

    private String onlineKey(Long activityId, Long userId) {
        return ONLINE_KEY_PREFIX + activityId + ":" + userId;
    }

    private String queueKey(Long activityId, Long userId) {
        return QUEUE_KEY_PREFIX + activityId + ":" + userId;
    }
}
