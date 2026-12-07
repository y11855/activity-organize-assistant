package com.aiapp.activityassistant.config.shiro;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.io.Serializable;
import java.util.List;
import java.util.Set;

/**
 * Shiro 认证主体：认证通过后由 {@link UserRealm} 构建，
 * 过滤器再据此填充 {@code UserContext}，避免同一请求重复查库。
 */
@Data
@AllArgsConstructor
public class LoginUser implements Serializable {

    /** 用户 ID：写入 UserContext，业务层据此判断数据归属 */
    private Long id;

    /** 用户名：日志采集直接使用，避免额外查库 */
    private String username;

    /** 角色编码列表，供 {@code @RequiresRoles} 与前端菜单使用 */
    private List<String> roles;

    /** 权限编码集合，供 {@code @RequiresPermissions} 判断 */
    private Set<String> permissions;
}
