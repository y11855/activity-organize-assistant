package com.aiapp.activityassistant.common.context;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：ThreadLocal 用户上下文在无身份时的回退与清理。
 */
class UserContextTest {

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("未设置上下文时读取用户 ID 会抛未授权异常")
    void currentUserIdWithoutContextThrowsUnauthorized() {
        UserContext.clear();

        BusinessException exception = assertThrows(BusinessException.class, UserContext::getCurrentUserId);

        assertEquals(ResultCode.UNAUTHORIZED.getCode(), exception.getCode());
        assertNull(UserContext.getCurrentUserIdOrNull());
    }

    @Test
    @DisplayName("未设置上下文时角色和权限返回空集合")
    void emptyContextReturnsEmptyRolesAndPermissions() {
        UserContext.clear();

        assertTrue(UserContext.getRoles().isEmpty());
        assertTrue(UserContext.getPermissions().isEmpty());
    }

    @Test
    @DisplayName("空角色和空权限会被规范化，clear 后彻底清除身份")
    void nullCollectionsAreNormalizedAndCleared() {
        UserContext.setCurrentUser(9L, null, null);
        UserContext.setCurrentUserName("tester");

        assertEquals(9L, UserContext.getCurrentUserId());
        assertTrue(UserContext.getRoles().isEmpty());
        assertTrue(UserContext.getPermissions().isEmpty());
        assertEquals("tester", UserContext.getCurrentUserName());

        UserContext.clear();
        assertNull(UserContext.getCurrentUserIdOrNull());
        assertNull(UserContext.getCurrentUserName());
        assertTrue(UserContext.getRoles().isEmpty());
        assertTrue(UserContext.getPermissions().isEmpty());
    }

    @Test
    @DisplayName("权限集合按编码判断且不受外部列表修改影响")
    void permissionsAreCopiedAndChecked() {
        List<String> permissions = new java.util.ArrayList<>(List.of("activity:view"));
        UserContext.setCurrentUser(1L, List.of("member"), permissions);
        permissions.add("activity:manage");

        assertTrue(UserContext.hasPermission("activity:view"));
        assertFalse(UserContext.hasPermission("activity:manage"));
    }
}
