package com.aiapp.activityassistant.config.shiro;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.subject.Subject;
import org.apache.shiro.web.filter.authc.AuthenticatingFilter;
import org.springframework.http.MediaType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Shiro 框架（Bearer Token 过滤器）：从 {@code Authorization} 头取出 token 交给 Shiro 认证，
 * 认证成功后填充 {@link UserContext}，请求结束时清理，避免 ThreadLocal 泄漏。
 *
 * <p>不使用 Shiro Session：每个请求凭 token 重新认证，保持完全无状态。</p>
 */
public class BearerTokenFilter extends AuthenticatingFilter {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final String BEARER_PREFIX = "Bearer ";

    /** 从请求头解析 Bearer token 并封装为 Shiro 认证凭证 */
    @Override
    protected AuthenticationToken createToken(ServletRequest request, ServletResponse response) {
        String token = extractToken((HttpServletRequest) request);
        return token == null ? null : new BearerAuthenticationToken(token);
    }

    /** 恒返回 false，确保每个请求都进入 {@link #onAccessDenied} 重新认证 */
    @Override
    protected boolean isAccessAllowed(ServletRequest request, ServletResponse response, Object mappedValue) {
        // 一律走 onAccessDenied → executeLogin，保证每次请求都用 token 重新认证
        return false;
    }

    /** 缺少 token 直接返回 401；否则交给 Shiro 执行认证 */
    @Override
    protected boolean onAccessDenied(ServletRequest request, ServletResponse response) throws Exception {
        if (extractToken((HttpServletRequest) request) == null) {
            writeUnauthorized(response, ResultCode.UNAUTHORIZED.getMessage());
            return false;
        }
        return executeLogin(request, response);
    }

    /**
     * 认证成功：把用户身份、角色、权限写入 {@link UserContext}，供后续拦截器与业务使用。
     *
     * <p>此处只写 ThreadLocal，不创建 Shiro Session；清理由 {@link #doFilterInternal} 的 finally 负责。</p>
     */
    @Override
    protected boolean onLoginSuccess(AuthenticationToken token, Subject subject,
            ServletRequest request, ServletResponse response) {
        if (subject.getPrincipal() instanceof LoginUser loginUser) {
            UserContext.setCurrentUser(loginUser.getId(), loginUser.getRoles(),
                    loginUser.getPermissions().stream().toList());
            // 日志采集需要用户名，这里顺手写入上下文，避免每次请求再查一次用户表
            UserContext.setCurrentUserName(loginUser.getUsername());
        }
        // 继续执行后续过滤器与业务逻辑
        return true;
    }

    /**
     * 认证失败：以统一响应结构写出 401，不再继续过滤器链。
     *
     * <p>这里手工序列化而非抛异常，是因为过滤器阶段还没有进入 Spring MVC 的异常处理链路。</p>
     */
    @Override
    protected boolean onLoginFailure(AuthenticationToken token, AuthenticationException e,
            ServletRequest request, ServletResponse response) {
        String message = e.getMessage() == null ? ResultCode.UNAUTHORIZED.getMessage() : e.getMessage();
        try {
            writeUnauthorized(response, message);
        } catch (IOException ex) {
            throw new IllegalStateException("写出认证失败响应时出错", ex);
        }
        return false;
    }

    /** 在 finally 中清理 ThreadLocal，线程被复用时不会残留上一个用户身份 */
    @Override
    public void doFilterInternal(ServletRequest request, ServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        try {
            super.doFilterInternal(request, response, chain);
        } finally {
            UserContext.clear();
        }
    }

    /** 解析 {@code Authorization: Bearer <token>}，格式不符或无头时返回 null */
    private String extractToken(HttpServletRequest request) {
        String authorization = request.getHeader("Authorization");
        if (authorization != null && authorization.startsWith(BEARER_PREFIX)) {
            return authorization.substring(BEARER_PREFIX.length());
        }
        return null;
    }

    /** 输出统一失败响应体，状态码固定 401 */
    private void writeUnauthorized(ServletResponse response, String message) throws IOException {
        HttpServletResponse resp = (HttpServletResponse) response;
        resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        resp.setContentType(MediaType.APPLICATION_JSON_VALUE);
        resp.setCharacterEncoding(StandardCharsets.UTF_8.name());
        resp.getWriter().write(OBJECT_MAPPER.writeValueAsString(
                Result.fail(ResultCode.UNAUTHORIZED.getCode(), message)));
    }
}
