package com.aiapp.activityassistant.config;

import com.aiapp.activityassistant.common.log.LogInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：拦截器与静态资源映射配置。
 */
class WebMvcConfigTest {

    @Test
    @DisplayName("注册幂等与日志两个全局拦截器")
    void registersInterceptors() {
        WebMvcConfig config = new WebMvcConfig(mock(IdempotentInterceptor.class),
                mock(LogInterceptor.class));
        InterceptorRegistry registry = new InterceptorRegistry();

        config.addInterceptors(registry);

        assertEquals(2, ((java.util.List<?>) ReflectionTestUtils.invokeMethod(
                registry, "getInterceptors")).size());
    }

    @Test
    @DisplayName("上传目录映射为 /uploads/** 的文件资源")
    void mapsUploadDirectory() {
        WebMvcConfig config = new WebMvcConfig(mock(IdempotentInterceptor.class),
                mock(LogInterceptor.class));
        ReflectionTestUtils.setField(config, "uploadDir", "uploads");
        ResourceHandlerRegistry registry = mock(ResourceHandlerRegistry.class);
        ResourceHandlerRegistration registration = mock(ResourceHandlerRegistration.class);
        when(registry.addResourceHandler("/uploads/**")).thenReturn(registration);
        when(registration.addResourceLocations(anyString())).thenReturn(registration);

        config.addResourceHandlers(registry);

        verify(registration).addResourceLocations(org.mockito.ArgumentMatchers.startsWith("file:"));
    }
}
