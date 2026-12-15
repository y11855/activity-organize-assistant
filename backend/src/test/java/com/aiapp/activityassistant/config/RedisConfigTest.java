package com.aiapp.activityassistant.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

/**
 * 单元测试：RedisTemplate 的 key/value 序列化配置。
 */
class RedisConfigTest {

    @Test
    @DisplayName("key 使用字符串序列化，value 使用带类型信息的 JSON 序列化")
    void redisTemplateSerializersAreConfigured() {
        RedisConfig config = new RedisConfig();
        RedisTemplate<String, Object> template =
                config.redisTemplate(mock(RedisConnectionFactory.class));

        assertNotNull(template.getConnectionFactory());
        assertInstanceOf(StringRedisSerializer.class, template.getKeySerializer());
        assertInstanceOf(StringRedisSerializer.class, template.getHashKeySerializer());
        assertInstanceOf(GenericJackson2JsonRedisSerializer.class, template.getValueSerializer());
        assertInstanceOf(GenericJackson2JsonRedisSerializer.class, template.getHashValueSerializer());
    }
}
