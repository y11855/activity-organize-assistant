package com.aiapp.activityassistant.common.redis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：RedisService 的 key 前缀、原子锁与集合/列表操作。
 */
@ExtendWith(MockitoExtension.class)
class RedisServiceTest {

    @Mock
    private RedisTemplate<String, Object> redisTemplate;
    @Mock
    private ValueOperations<String, Object> valueOperations;
    @Mock
    private SetOperations<String, Object> setOperations;
    @Mock
    private ListOperations<String, Object> listOperations;

    private RedisService service;

    @BeforeEach
    void setUp() {
        service = new RedisService(redisTemplate);
    }

    @Test
    @DisplayName("普通读写、删除、存在性与过期都会补全全局前缀")
    void valueOperationsUsePrefix() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.get("activity:k")).thenReturn("v");
        when(redisTemplate.delete("activity:k")).thenReturn(true);
        when(redisTemplate.hasKey("activity:k")).thenReturn(true);
        Duration ttl = Duration.ofSeconds(30);
        when(redisTemplate.expire("activity:k", ttl)).thenReturn(true);

        service.set("k", "v");
        service.set("k", "v", ttl);
        assertEquals("v", service.get("k"));
        assertTrue(service.delete("k"));
        assertTrue(service.hasKey("k"));
        assertTrue(service.expire("k", ttl));

        verify(valueOperations).set("activity:k", "v");
        verify(valueOperations).set("activity:k", "v", ttl);
    }

    @Test
    @DisplayName("setIfAbsent 把 true/null 都转换为布尔结果")
    void setIfAbsentHandlesNull() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        Duration ttl = Duration.ofSeconds(30);
        when(valueOperations.setIfAbsent("activity:lock", "1", ttl))
                .thenReturn(true, false, null);

        assertTrue(service.setIfAbsent("lock", "1", ttl));
        assertFalse(service.setIfAbsent("lock", "1", ttl));
        assertFalse(service.setIfAbsent("lock", "1", ttl));
    }

    @Test
    @DisplayName("首次自增才设置过期，后续自增不续期")
    void incrementOnlySetsExpireOnFirstValue() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        Duration ttl = Duration.ofHours(1);
        when(valueOperations.increment("activity:counter")).thenReturn(1L, 2L);
        when(redisTemplate.expire("activity:counter", ttl)).thenReturn(true);

        assertEquals(1L, service.increment("counter", ttl));
        assertEquals(2L, service.increment("counter", ttl));

        verify(redisTemplate, times(1)).expire("activity:counter", ttl);
    }

    @Test
    @DisplayName("集合增删查委托 SetOperations")
    void setOperationsAreDelegated() {
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        when(setOperations.add("activity:tags", "a", "b")).thenReturn(2L);
        when(setOperations.members("activity:tags")).thenReturn(Set.of("a", "b"));
        when(setOperations.remove("activity:tags", "a")).thenReturn(1L);

        assertEquals(2L, service.sAdd("tags", "a", "b"));
        assertEquals(Set.of("a", "b"), service.sMembers("tags"));
        assertEquals(1L, service.sRemove("tags", "a"));
    }

    @Test
    @DisplayName("列表推送会裁剪长度并读取区间")
    void listOperationsPushAndRange() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.range("activity:feed", 0, 9)).thenReturn(List.of("item"));

        service.pushCapped("feed", "item", 20);

        assertEquals(List.of("item"), service.range("feed", 0, 9));
        verify(listOperations).leftPush("activity:feed", "item");
        verify(listOperations).trim("activity:feed", 0, 19L);
    }

    @Test
    @DisplayName("列表为空时返回空集合")
    void rangeNullReturnsEmpty() {
        when(redisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.range("activity:feed", 0, 9)).thenReturn(null);

        assertTrue(service.range("feed", 0, 9).isEmpty());
    }
}
