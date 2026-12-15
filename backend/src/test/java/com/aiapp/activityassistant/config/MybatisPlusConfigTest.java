package com.aiapp.activityassistant.config;

import com.baomidou.mybatisplus.core.incrementer.IdentifierGenerator;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：雪花 ID 生成器与 MySQL 分页插件配置。
 */
class MybatisPlusConfigTest {

    @Test
    @DisplayName("自定义 workerId 可生成非空 ID，分页插件已注册")
    void generatesIdAndRegistersPagination() {
        MybatisPlusConfig config = new MybatisPlusConfig();
        ReflectionTestUtils.setField(config, "workerId", 1L);

        IdentifierGenerator generator = config.identifierGenerator();
        MybatisPlusInterceptor interceptor = config.mybatisPlusInterceptor();

        assertNotNull(generator.nextId(new Object()));
        assertTrue(generator.nextId(new Object()).longValue() > 0);
        assertEquals(1, interceptor.getInterceptors().size());
    }
}
