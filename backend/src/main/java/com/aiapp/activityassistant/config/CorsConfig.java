package com.aiapp.activityassistant.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

/**
 * Spring Web 跨域配置（CORS）：只放行配置里列出的前端来源。
 *
 * 认证依赖 Authorization 头而非 Cookie，因此关闭 allowCredentials；
 * 「任意来源 + 携带凭据」会让任何站点都能读取登录态下的响应，属于必须避免的配置。
 * 允许来源通过 app.cors.allowed-origins 注入，生产用 APP_CORS_ORIGINS 指定真实域名。
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    /** 允许的前端来源，逗号分隔 */
    @Value("${app.cors.allowed-origins}")
    private String allowedOrigins;

    /** 对全部接口生效，覆盖实际跨域请求与 OPTIONS 预检 */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        String[] origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);
        registry.addMapping("/**")
                .allowedOrigins(origins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .allowCredentials(false)
                .maxAge(3600);
    }
}
