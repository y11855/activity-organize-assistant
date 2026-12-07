package com.aiapp.activityassistant.common.context;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 当前登录用户上下文（ThreadLocal）：保存用户 ID、角色与权限编码，供权限控制使用。
 * Web 请求由 Shiro 的 BearerTokenFilter 填充；异步线程（如 Agent 编排）需显式 set/clear。
 *
 * <p>ThreadLocal 值随线程复用存活，Web 请求必须在过滤器 finally 中调用 {@link #clear()}，
 * 否则线程被重新借用时会读到上一个用户的身份，造成越权。异步线程须自行保证清理。</p>
 */
public class UserContext {

    private static final ThreadLocal<Long> CURRENT_USER_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> USER_NAME = new ThreadLocal<>();
    private static final ThreadLocal<List<String>> ROLES = new ThreadLocal<>();
    private static final ThreadLocal<Set<String>> PERMISSIONS = new ThreadLocal<>();

    /**
     * 仅设置用户 ID（异步线程复用场景：只需身份，无需权限判断）
     */
    public static void setCurrentUserId(Long userId) {
        CURRENT_USER_ID.set(userId);
    }

    /**
     * 记录当前用户名（日志采集直接取用，避免每个请求额外查库）
     */
    public static void setCurrentUserName(String userName) {
        USER_NAME.set(userName);
    }

    /** 当前用户名；未登录或未设置时返回 null */
    public static String getCurrentUserName() {
        return USER_NAME.get();
    }

    /**
     * 设置完整上下文（Web 请求由拦截器调用）
     */
    public static void setCurrentUser(Long userId, List<String> roles, List<String> permissions) {
        CURRENT_USER_ID.set(userId);
        ROLES.set(roles == null ? Collections.emptyList() : roles);
        PERMISSIONS.set(permissions == null ? Collections.emptySet()
                : new java.util.HashSet<>(permissions));
    }

    /**
     * 获取当前登录用户 ID；无上下文（未登录）时抛 401
     */
    public static Long getCurrentUserId() {
        Long id = CURRENT_USER_ID.get();
        if (id == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        return id;
    }

    /**
     * 获取当前登录用户 ID，未登录返回 null（日志采集等旁路场景使用，不抛异常）
     */
    public static Long getCurrentUserIdOrNull() {
        return CURRENT_USER_ID.get();
    }

    /** 当前用户角色编码；无上下文时返回空列表 */
    public static List<String> getRoles() {
        List<String> roles = ROLES.get();
        return roles == null ? Collections.emptyList() : roles;
    }

    /** 当前用户权限编码；无上下文时返回空集合 */
    public static Set<String> getPermissions() {
        Set<String> permissions = PERMISSIONS.get();
        return permissions == null ? Collections.emptySet() : permissions;
    }

    /** 是否拥有指定权限 */
    public static boolean hasPermission(String code) {
        return getPermissions().contains(code);
    }

    /**
     * 清空当前线程的全部上下文，必须与 set 成对调用，防止线程池复用导致身份串号。
     */
    public static void clear() {
        CURRENT_USER_ID.remove();
        USER_NAME.remove();
        ROLES.remove();
        PERMISSIONS.remove();
    }
}
