package com.aiapp.activityassistant.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring Web 跨域配置（CORS）：允许前端跨域访问后端接口。
 *
 * <p>携带 Cookie 时浏览器禁止使用通配 {@code *}，因此这里用 allowedOriginPatterns 匹配任意来源；
 * 预检结果缓存 1 小时，减少 OPTIONS 请求开销。</p>
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    /** 对全部接口生效，覆盖实际跨域请求与 OPTIONS 预检 */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOriginPatterns("*")
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
