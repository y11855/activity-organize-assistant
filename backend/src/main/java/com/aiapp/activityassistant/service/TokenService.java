package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.redis.RedisService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.Set;

/**
 * 业务实现：登录 token 的签发、解析与吊销。
 *
 * <p>token 本身是 JWT（HS256 签名，包含 userId / jti / 过期时间），
 * 同时仍在 Redis 中保存「token → 用户 ID」与「用户 → token 集合」：
 * 前者用于主动吊销，后者用于重置密码、禁用、删除账号时一次性吊销该用户的全部会话。</p>
 *
 * <p>JWT 负责验签和绝对过期，Redis 负责会话状态和 24 小时空闲过期：
 * 只有二者同时有效才放行，因此既能无状态验签，也能主动下线。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TokenService {

    /** 登录 token 在 Redis 中的 key 前缀（RedisService 会再补全局前缀 activity:） */
    private static final String TOKEN_KEY = "login:token:";
    /** 用户维度的 token 集合，用于重置密码/禁用/删除时一次性吊销 */
    // 【答辩·鉴权】这个集合是"改密码后踢掉所有设备"的关键。
    // 没有它就只能靠 token 自然过期（24 小时），无法即时让全端下线。
    private static final String USER_TOKENS_KEY = "login:user-tokens:";
    private static final Duration TOKEN_TTL = Duration.ofHours(24);

    private final RedisService redisService;
    private final JwtService jwtService;

    /**
     * 签发 token，并记录到用户 token 集合。
     */
    public String issue(Long userId) {
        // 【答辩·鉴权】JWT 自带签名和过期时间；Redis 仍存一份，解决 JWT 无法主动吊销的问题。
        String token = jwtService.issue(userId);
        // value 存字符串，避免小数字 ID 反序列化成 Integer 导致类型转换问题
        // 【答辩·鉴权】这是个真实踩过的坑：Redis 的 JSON 反序列化会把小数字变 Integer，
        // 之后 Long.valueOf(...) 强转就炸了。统一存 String 最稳。
        redisService.set(TOKEN_KEY + token, String.valueOf(userId), TOKEN_TTL);
        redisService.sAdd(USER_TOKENS_KEY + userId, token);
        redisService.expire(USER_TOKENS_KEY + userId, TOKEN_TTL);
        return token;
    }

    /**
     * 解析 token → 用户 ID；签名无效、过期或 Redis 会话已吊销时返回 null。
     *
     * 命中即续期 Redis，让活跃用户不会因闲置 24 小时被强制下线；
     * JWT 的绝对有效期（默认 7 天）由 JwtService 控制。
     */
    public Long resolveUserId(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        // 先验签：签名错误/过期的 JWT 不再访问 Redis
        Long jwtUserId = jwtService.parseUserId(token);
        if (jwtUserId == null) {
            return null;
        }
        Object value = redisService.get(TOKEN_KEY + token);
        if (value == null) {
            return null;
        }
        try {
            Long redisUserId = Long.valueOf(String.valueOf(value));
            // Redis 中的会话必须与 JWT 主体一致，避免异常数据串用户
            if (!jwtUserId.equals(redisUserId)) {
                log.warn("JWT 与 Redis 会话用户不一致, token 已拒绝");
                return null;
            }
            // 命中后续期，保持活跃用户不过期
            // 【答辩·鉴权】这是"滑动过期"：只要 24 小时内有过请求，登录态就一直续下去；
            // 连续 24 小时不用才失效。用户体验与安全的折中。
            redisService.expire(TOKEN_KEY + token, TOKEN_TTL);
            return redisUserId;
        } catch (NumberFormatException e) {
            log.warn("Redis 登录 token 对应用户 ID 格式非法: {}", value);
            return null;
        }
    }

    /**
     * 吊销单个 token。
     *
     * 同时从用户 token 集合中移除，避免集合无限增长。
     */
    public void revoke(String token) {
        if (token == null || token.isBlank()) {
            return;
        }
        Object value = redisService.get(TOKEN_KEY + token);
        redisService.delete(TOKEN_KEY + token);
        if (value != null) {
            redisService.sRemove(USER_TOKENS_KEY + String.valueOf(value), token);
        }
    }

    /**
     * 吊销某个用户的全部 token（重置密码、禁用、删除账号时调用）。
     */
    public void revokeAll(Long userId) {
        if (userId == null) {
            return;
        }
        Set<Object> tokens = redisService.sMembers(USER_TOKENS_KEY + userId);
        if (tokens != null) {
            for (Object token : tokens) {
                redisService.delete(TOKEN_KEY + String.valueOf(token));
            }
        }
        redisService.delete(USER_TOKENS_KEY + userId);
    }
}
