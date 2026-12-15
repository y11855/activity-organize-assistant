package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.dto.AdminUserCreateDTO;
import com.aiapp.activityassistant.dto.ResetPasswordDTO;
import com.aiapp.activityassistant.dto.UserRoleAssignDTO;
import com.aiapp.activityassistant.dto.UserStatusDTO;
import com.aiapp.activityassistant.service.RbacService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 单元测试：后台用户管理控制器委托。
 */
@ExtendWith(MockitoExtension.class)
class AdminUserControllerTest {

    @Mock
    private RbacService rbacService;

    private AdminUserController controller;

    @BeforeEach
    void setUp() {
        controller = new AdminUserController(rbacService);
        UserContext.setCurrentUser(1L, List.of("admin"), List.of("system:user:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("分页、新建、分配角色、状态、密码与删除接口均委托 RbacService")
    void userAdminEndpointsDelegate() {
        PageQuery query = new PageQuery();
        AdminUserCreateDTO create = new AdminUserCreateDTO();
        create.setUsername("newuser");
        create.setRoleIds(List.of(2L));
        UserRoleAssignDTO roles = new UserRoleAssignDTO();
        roles.setRoleIds(List.of(2L));
        UserStatusDTO status = new UserStatusDTO();
        status.setStatus(0);
        ResetPasswordDTO password = new ResetPasswordDTO();
        password.setPassword("cipher");
        when(rbacService.createUser(create)).thenReturn(9L);

        controller.page("new", 1, query);
        assertEquals(9L, controller.create(create).getData());
        controller.assignRoles(9L, roles);
        controller.updateStatus(9L, status);
        controller.resetPassword(9L, password);
        controller.delete(9L);

        verify(rbacService).pageUsers(query, "new", 1);
        verify(rbacService).assignUserRoles(9L, List.of(2L), 1L);
        verify(rbacService).updateUserStatus(9L, 0, 1L);
        verify(rbacService).resetPassword(9L, "cipher");
        verify(rbacService).deleteUser(9L, 1L);
    }
}
