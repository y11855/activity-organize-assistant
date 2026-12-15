package com.aiapp.activityassistant.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：Jackson 全局 Long 转字符串与草稿时间序列化配置。
 */
class JacksonConfigTest {

    @Test
    @DisplayName("Long 与 long 都序列化为字符串")
    void longSerializedAsString() throws Exception {
        JacksonConfig config = new JacksonConfig();
        Jackson2ObjectMapperBuilder builder = Jackson2ObjectMapperBuilder.json();
        config.longToStringCustomizer().customize(builder);
        ObjectMapper mapper = builder.build();

        assertTrue("\"1\"".equals(mapper.writeValueAsString(1L)));
        assertTrue("\"2\"".equals(mapper.writeValueAsString(2L)));
    }

    @Test
    @DisplayName("草稿 ObjectMapper 支持 LocalDateTime ISO 字符串")
    void draftMapperHandlesLocalDateTime() throws Exception {
        ObjectMapper mapper = new JacksonConfig().draftObjectMapper();

        String json = mapper.writeValueAsString(LocalDateTime.of(2026, 1, 2, 3, 4, 5));

        assertTrue(json.startsWith("\"2026-01-02T03:04:05"));
    }
}
