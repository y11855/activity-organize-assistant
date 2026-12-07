package com.aiapp.activityassistant.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * API 文档配置 (Knife4j / OpenAPI 3)。
 *
 * <p>仅定义文档基础信息，接口由注解自动扫描；文档页面本身在 Shiro 白名单中放行。</p>
 */
@Configuration
public class SwaggerConfig {

    /** 文档元信息：标题、描述、版本与许可证 */
    @Bean
    public OpenAPI openAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("活动管家 API")
                        .description("社团/班级活动组织 AI 助手接口文档")
                        .version("v0.0.1")
                        .license(new License().name("Apache 2.0")));
    }
}
