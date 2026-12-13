package com.aiapp.activityassistant.ws;

import cn.hutool.core.util.IdUtil;
import com.aiapp.activityassistant.common.redis.RedisService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * WebSocket 握手票据：替代「令牌放在连接 URL 查询串」的做法。
 *
 * 票据 60 秒内有效、消费即删除，且与「用户 + 活动」绑定；即使被代理访问日志记录下来，
 * 也无法在有效期内复用，避免登录令牌以明文形式长期留存在日志中。
 */
@Component
@RequiredArgsConstructor
public class ChatWsTicketService {

    /** 票据在 Redis 中的 key 前缀（RedisService 会再补全局前缀 activity:） */
    private static final String TICKET_KEY = "chat:ws-ticket:";
    /** 票据有效期：仅覆盖「取票到握手」的瞬时窗口 */
    private static final Duration TICKET_TTL = Duration.ofSeconds(60);

    private final RedisService redisService;

    /**
     * 签发票据，值为 {@code userId:activityId}，供握手阶段还原连接身份。
     */
    public String issue(Long userId, Long activityId) {
        String ticket = IdUtil.fastSimpleUUID();
        redisService.set(TICKET_KEY + ticket, userId + ":" + activityId, TICKET_TTL);
        return ticket;
    }

    /**
     * 消费票据：读取后立即删除，保证一次性使用。
     *
     * @return 票据对应的用户与活动；票据不存在、已过期或格式异常时返回 {@code null}
     */
    public Ticket consume(String ticket) {
        if (ticket == null || ticket.isBlank()) {
            return null;
        }
        String key = TICKET_KEY + ticket;
        Object value = redisService.get(key);
        if (value == null) {
            return null;
        }
        redisService.delete(key);
        String[] parts = String.valueOf(value).split(":");
        if (parts.length != 2) {
            return null;
        }
        try {
            return new Ticket(Long.valueOf(parts[0]), Long.valueOf(parts[1]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 票据内容：建立连接的用户与目标活动 */
    public record Ticket(Long userId, Long activityId) {
    }
}
