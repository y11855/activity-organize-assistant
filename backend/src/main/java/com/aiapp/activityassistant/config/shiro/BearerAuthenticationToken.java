package com.aiapp.activityassistant.config.shiro;

import org.apache.shiro.authc.AuthenticationToken;

/**
 * Shiro 框架：Bearer 认证凭证，对应请求头 {@code Authorization: Bearer <token>}。
 * principal 与 credentials 均为 Redis 中的登录 token 字符串。
 */
public class BearerAuthenticationToken implements AuthenticationToken {

    /** 登录 token：即 Redis 中保存的会话凭证，认证时用于反查用户 */
    private final String token;

    /** 用请求头中解析出的 token 构造凭证 */
    public BearerAuthenticationToken(String token) {
        this.token = token;
    }

    /** principal 取 token：UserRealm 据此反查用户，认证前尚不知道用户 ID */
    @Override
    public Object getPrincipal() {
        return token;
    }

    /** 无状态服务不做二次凭证比对，credentials 与 principal 相同 */
    @Override
    public Object getCredentials() {
        return token;
    }
}
