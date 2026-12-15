package com.aiapp.activityassistant.config;

import io.swagger.v3.oas.models.OpenAPI;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 单元测试：OpenAPI 基础文档信息。
 */
class SwaggerConfigTest {

    @Test
    @DisplayName("文档标题、描述、版本与许可证正确")
    void openApiInfoIsConfigured() {
        OpenAPI openAPI = new SwaggerConfig().openAPI();

        assertEquals("活动管家 API", openAPI.getInfo().getTitle());
        assertEquals("v0.0.1", openAPI.getInfo().getVersion());
        assertEquals("Apache 2.0", openAPI.getInfo().getLicense().getName());
    }
}
