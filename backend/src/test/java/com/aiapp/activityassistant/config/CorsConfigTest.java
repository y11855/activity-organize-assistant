package com.aiapp.activityassistant.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：CORS 白名单解析与全局映射。
 */
class CorsConfigTest {

    @Test
    @DisplayName("逗号分隔来源会去空格、过滤空项并关闭凭证")
    void registersAllowedOrigins() {
        CorsConfig config = new CorsConfig();
        ReflectionTestUtils.setField(config, "allowedOrigins", "http://a.com, http://b.com , ");
        CorsRegistry registry = new CorsRegistry();

        config.addCorsMappings(registry);

        Map<String, CorsConfiguration> configurations =
                ReflectionTestUtils.invokeMethod(registry, "getCorsConfigurations");
        CorsConfiguration cors = configurations.get("/**");
        assertEquals(2, cors.getAllowedOrigins().size());
        assertTrue(cors.getAllowedOrigins().contains("http://a.com"));
        assertTrue(cors.getAllowedOrigins().contains("http://b.com"));
        assertTrue(cors.getAllowedMethods().contains("GET"));
        assertFalse(cors.getAllowCredentials());
        assertEquals(3600L, cors.getMaxAge());
    }
}
