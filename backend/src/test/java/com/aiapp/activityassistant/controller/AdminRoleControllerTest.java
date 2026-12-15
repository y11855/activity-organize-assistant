package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.dto.RolePermissionAssignDTO;
import com.aiapp.activityassistant.dto.RoleSaveDTO;
import com.aiapp.activityassistant.service.RbacService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：后台角色权限控制器委托。
 */
@ExtendWith(MockitoExtension.class)
class AdminRoleControllerTest {

    @Mock
    private RbacService rbacService;

    private AdminRoleController controller;

    @BeforeEach
    void setUp() {
        controller = new AdminRoleController(rbacService);
    }

    @Test
    @DisplayName("角色、权限、增删改与授权接口均委托 RbacService")
    void roleEndpointsDelegate() {
        RoleSaveDTO save = new RoleSaveDTO();
        save.setCode("leader");
        save.setName("负责人");
        RolePermissionAssignDTO assign = new RolePermissionAssignDTO();
        assign.setPermissionCodes(List.of("activity:view"));
        when(rbacService.createRole(save)).thenReturn(8L);

        controller.roles();
        controller.permissions();
        assertEquals(8L, controller.create(save).getData());
        controller.update(8L, save);
        controller.delete(8L);
        controller.assignPermissions(8L, assign);

        verify(rbacService).listRoles();
        verify(rbacService).listPermissions();
        verify(rbacService).updateRole(8L, save);
        verify(rbacService).deleteRole(8L);
        verify(rbacService).assignPermissions(8L, List.of("activity:view"));
    }
}
