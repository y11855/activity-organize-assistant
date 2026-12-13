package com.aiapp.activityassistant.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * 上传文件访问校验过滤器：只拦截 {@code /uploads/**}，校验签名与过期时间。
 *
 * 上传目录是静态资源映射，Shiro 对其匿名放行；若不做校验，任何拿到地址的人都能下载
 * 活动资料与聊天媒体。这里用 {@link MediaUrlSigner} 生成的签名地址做二次把关：
 * 缺少签名、签名不符或已过期一律返回 403，其余请求（含其他业务接口）直接放行。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MediaSignatureFilter extends OncePerRequestFilter {

    /** 上传目录的访问前缀（不含 context-path） */
    private static final String UPLOAD_PREFIX = "/uploads/";

    private final MediaUrlSigner mediaUrlSigner;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(request.getContextPath() + UPLOAD_PREFIX);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String uri = request.getRequestURI();
        // 相对路径：去掉 context-path 与 /uploads/ 前缀，与生成签名时的入参保持一致
        String relativePath = uri.substring(request.getContextPath().length() + UPLOAD_PREFIX.length());
        String exp = request.getParameter(MediaUrlSigner.PARAM_EXP);
        String sig = request.getParameter(MediaUrlSigner.PARAM_SIG);

        if (!mediaUrlSigner.verify(relativePath, exp, sig)) {
            log.warn("[上传文件] 访问签名无效 path={}, ip={}", relativePath, request.getRemoteAddr());
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "文件访问地址无效或已过期");
            return;
        }
        filterChain.doFilter(request, response);
    }
}
