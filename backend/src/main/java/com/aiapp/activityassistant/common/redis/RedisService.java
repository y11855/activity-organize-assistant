package com.aiapp.activityassistant.common.redis;

import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Redis 操作工具类：缓存读写、过期、原子抢占（幂等/分布式锁）。
 *
 * 所有方法自动补全 {@link #KEY_PREFIX}，调用方只传业务 key 即可；
 * value 由 {@code RedisConfig} 的 JSON 序列化器读写，缓存对象需保证可反序列化。
 */
@Component
@RequiredArgsConstructor
public class RedisService {

    /** 全局 key 前缀，避免和其他项目共用 Redis 时冲突 */
    public static final String KEY_PREFIX = "activity:";

    private final RedisTemplate<String, Object> redisTemplate;

    /**
     * 过期时间加 ±10% 随机抖动（缓存雪崩防护）。
     *
     * 同一批活动如果都在同一秒写入缓存，固定 TTL 会让它们在同一秒集中失效，
     * 瞬间的并发回源就会压到数据库上；抖动把这些过期时间打散。
     */
    public static Duration jitter(Duration timeout) {
        long millis = timeout.toMillis();
        if (millis <= 10) {
            return timeout;
        }
        long offset = ThreadLocalRandom.current().nextLong(-millis / 10, millis / 10 + 1);
        return Duration.ofMillis(millis + offset);
    }

    /** 写入缓存（不带过期时间） */
    public void set(String key, Object value) {
        redisTemplate.opsForValue().set(KEY_PREFIX + key, value);
    }

    /** 写入缓存并设置过期时间 */
    public void set(String key, Object value, Duration timeout) {
        redisTemplate.opsForValue().set(KEY_PREFIX + key, value, timeout);
    }

    /** 读取缓存 */
    public Object get(String key) {
        return redisTemplate.opsForValue().get(KEY_PREFIX + key);
    }

    /** 删除缓存，返回是否删除成功 */
    public Boolean delete(String key) {
        return redisTemplate.delete(KEY_PREFIX + key);
    }

    /** 是否存在 */
    public Boolean hasKey(String key) {
        return redisTemplate.hasKey(KEY_PREFIX + key);
    }

    /** 设置过期时间 */
    public Boolean expire(String key, Duration timeout) {
        return redisTemplate.expire(KEY_PREFIX + key, timeout);
    }

    /**
     * 原子抢占（SET key value NX EX）：
     * 仅当 key 不存在时写入成功。用于幂等防重、分布式互斥。
     *
     * @return true=抢占成功；false=已被其他线程/节点占用
     */
    public boolean setIfAbsent(String key, String value, Duration timeout) {
        Boolean ok = redisTemplate.opsForValue()
                .setIfAbsent(KEY_PREFIX + key, value, timeout);
        return Boolean.TRUE.equals(ok);
    }

    /** 向集合添加元素 */
    public Long sAdd(String key, Object... values) {
        return redisTemplate.opsForSet().add(KEY_PREFIX + key, values);
    }

    /**
     * 计数自增（限流场景）：key 不存在时写入 1 并设置过期时间，后续只自增不续期。
     *
     * @return 自增后的计数值；Redis 不可用时返回 {@code null}
     */
    public Long increment(String key, Duration timeout) {
        String fullKey = KEY_PREFIX + key;
        Long value = redisTemplate.opsForValue().increment(fullKey);
        if (value != null && value == 1L) {
            redisTemplate.expire(fullKey, timeout);
        }
        return value;
    }

    /** 读取集合全部元素 */
    public java.util.Set<Object> sMembers(String key) {
        return redisTemplate.opsForSet().members(KEY_PREFIX + key);
    }

    /** 从集合移除元素 */
    public Long sRemove(String key, Object... values) {
        return redisTemplate.opsForSet().remove(KEY_PREFIX + key, values);
    }

    /** 向列表左侧插入并裁剪，仅保留最近 maxSize 条（大屏实时动态用） */
    public void pushCapped(String key, Object value, int maxSize) {
        redisTemplate.opsForList().leftPush(KEY_PREFIX + key, value);
        redisTemplate.opsForList().trim(KEY_PREFIX + key, 0, maxSize - 1L);
    }

    /** 读取列表区间，start=0 表示最新一条 */
    public java.util.List<Object> range(String key, long start, long end) {
        java.util.List<Object> list = redisTemplate.opsForList().range(KEY_PREFIX + key, start, end);
        return list == null ? java.util.Collections.emptyList() : list;
    }
}
