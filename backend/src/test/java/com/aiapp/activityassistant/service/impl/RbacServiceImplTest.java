package com.aiapp.activityassistant.service.impl;

import cn.hutool.crypto.digest.BCrypt;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.AdminUserCreateDTO;
import com.aiapp.activityassistant.dto.RoleSaveDTO;
import com.aiapp.activityassistant.entity.Permission;
import com.aiapp.activityassistant.entity.Role;
import com.aiapp.activityassistant.entity.RolePermission;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.entity.UserRole;
import com.aiapp.activityassistant.mapper.PermissionMapper;
import com.aiapp.activityassistant.mapper.RoleMapper;
import com.aiapp.activityassistant.mapper.RolePermissionMapper;
import com.aiapp.activityassistant.mapper.UserMapper;
import com.aiapp.activityassistant.mapper.UserRoleMapper;
import com.aiapp.activityassistant.service.LoginCryptoService;
import com.aiapp.activityassistant.service.TokenService;
import com.aiapp.activityassistant.vo.PermissionVO;
import com.aiapp.activityassistant.vo.RoleVO;
import com.aiapp.activityassistant.vo.UserAdminVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：RBAC 角色/权限缓存查询、角色与后台用户写操作。
 *
 * 以下行为按当前实现断言，测试中不做修正，待产品确认：
 * 1. listRoles 用 Collectors.toMap 组装权限映射，权限 code 为 null 时会抛空指针；
 * 2. getCachedCodes 注释说错误格式缓存会清除，实际只有 Redis 抛异常才删除，非字符串只当未命中；
 * 3. 最后管理员保护依赖 listRoleCodes 的 30 分钟缓存，绕过业务层改库时判断可能滞后；
 * 4. assignPermissions 只拦截 code=admin，其它内置角色（如 member）的权限仍可修改；
 * 5. updateRole 完全忽略 DTO 中的 code，前端传入新编码不会报错；
 * 6. createUser 先校验用户名重复、再校验角色、最后校验状态，报错优先级与直觉相反；
 * 7. admin 用户的全量权限缓存没有主动失效入口，新增权限后最多延迟 30 分钟可见。
 */
@ExtendWith(MockitoExtension.class)
@SuppressWarnings("unchecked")
class RbacServiceImplTest {

    private static final Duration TTL = Duration.ofMinutes(30);
    private static final String ROLES_KEY = "rbac:roles:";
    private static final String PERMS_KEY = "rbac:perms:";

    @Mock
    private RoleMapper roleMapper;
    @Mock
    private PermissionMapper permissionMapper;
    @Mock
    private UserRoleMapper userRoleMapper;
    @Mock
    private RolePermissionMapper rolePermissionMapper;
    @Mock
    private UserMapper userMapper;
    @Mock
    private LoginCryptoService loginCryptoService;
    @Mock
    private TokenService tokenService;
    @Mock
    private RedisService redisService;

    private RbacServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, Role.class);
        TableInfoHelper.initTableInfo(assistant, Permission.class);
        TableInfoHelper.initTableInfo(assistant, User.class);
        TableInfoHelper.initTableInfo(assistant, UserRole.class);
        TableInfoHelper.initTableInfo(assistant, RolePermission.class);
    }

    @BeforeEach
    void setUp() {
        service = new RbacServiceImpl(roleMapper, permissionMapper, userRoleMapper,
                rolePermissionMapper, userMapper, loginCryptoService, tokenService, redisService);
    }

    // ==================== 角色/权限查询 ====================

    @Test
    @DisplayName("角色编码缓存命中时直接返回且不查询数据库")
    void listRoleCodesHitCache() {
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin,member");

        assertEquals(List.of("admin", "member"), service.listRoleCodes(5L));
        verify(roleMapper, never()).selectRoleCodesByUserId(any());
        verify(redisService, never()).set(anyString(), any(), any());
    }

    @Test
    @DisplayName("角色编码缓存为空串时返回空列表且不查询数据库")
    void listRoleCodesEmptyCache() {
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("");

        assertEquals(List.of(), service.listRoleCodes(5L));
        verify(roleMapper, never()).selectRoleCodesByUserId(any());
    }

    @Test
    @DisplayName("角色编码缓存未命中时回源并写入逗号拼接缓存")
    void listRoleCodesMissCache() {
        when(roleMapper.selectRoleCodesByUserId(5L)).thenReturn(List.of("member"));

        assertEquals(List.of("member"), service.listRoleCodes(5L));
        verify(redisService).set(ROLES_KEY + 5L, "member", TTL);
    }

    @Test
    @DisplayName("角色编码查询结果为空时缓存空串")
    void listRoleCodesNullFromDatabase() {
        when(roleMapper.selectRoleCodesByUserId(5L)).thenReturn(null);

        assertEquals(List.of(), service.listRoleCodes(5L));
        verify(redisService).set(ROLES_KEY + 5L, "", TTL);
    }

    @Test
    @DisplayName("Redis读取异常时清除该key并回源数据库")
    void listRoleCodesRedisFailure() {
        when(redisService.get(ROLES_KEY + 5L)).thenThrow(new RuntimeException("redis down"));
        when(roleMapper.selectRoleCodesByUserId(5L)).thenReturn(List.of("member"));

        assertEquals(List.of("member"), service.listRoleCodes(5L));
        verify(redisService).delete(ROLES_KEY + 5L);
        verify(redisService).set(ROLES_KEY + 5L, "member", TTL);
    }

    @Test
    @DisplayName("缓存值不是字符串时视为未命中并回源")
    void listRoleCodesCacheWrongType() {
        when(redisService.get(ROLES_KEY + 5L)).thenReturn(List.of("admin"));
        when(roleMapper.selectRoleCodesByUserId(5L)).thenReturn(List.of("member"));

        assertEquals(List.of("member"), service.listRoleCodes(5L));
        verify(redisService).set(ROLES_KEY + 5L, "member", TTL);
    }

    @Test
    @DisplayName("用户没有任何角色时角色名称为空且不查角色表")
    void listRoleNamesWithoutRoles() {
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        assertEquals(List.of(), service.listRoleNames(5L));
        verify(roleMapper, never()).selectBatchIds(any());
    }

    @Test
    @DisplayName("角色名称按角色ID升序返回")
    void listRoleNamesOrderedById() {
        when(userRoleMapper.selectList(any())).thenReturn(List.of(userRole(5L, 20L), userRole(5L, 10L)));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(
                role(20L, "member", "成员", 0), role(10L, "admin", "管理员", 1)));

        assertEquals(List.of("管理员", "成员"), service.listRoleNames(5L));
    }

    @Test
    @DisplayName("非管理员按角色关联查询权限码并写入权限缓存")
    void listPermissionCodesForNormalUser() {
        when(permissionMapper.selectPermissionCodesByUserId(5L)).thenReturn(List.of("activity:view"));

        assertEquals(List.of("activity:view"), service.listPermissionCodes(5L));
        verify(redisService).set(PERMS_KEY + 5L, "activity:view", TTL);
    }

    @Test
    @DisplayName("管理员返回全量权限码并写入权限缓存")
    void listPermissionCodesForAdmin() {
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");
        when(permissionMapper.selectList(any())).thenReturn(List.of(
                permission(1L, "activity:view", "活动查看", "活动", 1),
                permission(2L, "task:view", "任务查看", "任务", 1),
                permission(3L, "system:user:manage", "用户管理", "系统", 1)));

        assertEquals(List.of("activity:view", "task:view", "system:user:manage"),
                service.listPermissionCodes(5L));
        verify(redisService).set(PERMS_KEY + 5L, "activity:view,task:view,system:user:manage", TTL);
    }

    @Test
    @DisplayName("权限码缓存命中时不访问权限表")
    void listPermissionCodesHitCache() {
        when(redisService.get(PERMS_KEY + 5L)).thenReturn("activity:view,task:view");

        assertEquals(List.of("activity:view", "task:view"), service.listPermissionCodes(5L));
        verifyNoInteractions(permissionMapper, roleMapper, userRoleMapper);
    }

    @Test
    @DisplayName("非管理员权限码查询为null时缓存空串")
    void listPermissionCodesNullFromDatabase() {
        when(permissionMapper.selectPermissionCodesByUserId(5L)).thenReturn(null);

        assertEquals(List.of(), service.listPermissionCodes(5L));
        verify(redisService).set(PERMS_KEY + 5L, "", TTL);
    }

    // ==================== 角色/权限列表 ====================

    @Test
    @DisplayName("角色列表聚合权限编码与用户数并忽略指向不存在权限的关联")
    void listRolesAggregatesPermissionsAndUserCount() {
        when(roleMapper.selectList(any())).thenReturn(List.of(
                role(1L, "admin", "管理员", 1), role(2L, "member", "成员", 0)));
        when(rolePermissionMapper.selectList(any())).thenReturn(List.of(
                rolePermission(1L, 100L), rolePermission(1L, 101L), rolePermission(2L, 999L)));
        when(permissionMapper.selectList(any())).thenReturn(List.of(
                permission(100L, "system:user:manage", "用户管理", "系统", 1),
                permission(101L, "activity:view", "活动查看", "活动", 2)));
        when(userRoleMapper.selectList(any())).thenReturn(List.of(
                userRole(5L, 1L), userRole(6L, 1L), userRole(7L, 2L)));

        List<RoleVO> roles = service.listRoles();

        assertEquals(2, roles.size());
        assertEquals(1L, roles.get(0).getId());
        assertEquals("admin", roles.get(0).getCode());
        assertEquals("管理员", roles.get(0).getName());
        assertEquals(1, roles.get(0).getBuiltin());
        assertEquals(List.of("system:user:manage", "activity:view"), roles.get(0).getPermissionCodes());
        assertEquals(2L, roles.get(0).getUserCount());
        assertEquals(List.of(), roles.get(1).getPermissionCodes());
        assertEquals(1L, roles.get(1).getUserCount());
    }

    @Test
    @DisplayName("角色列表为空时返回空集合")
    void listRolesEmpty() {
        when(roleMapper.selectList(any())).thenReturn(List.of());
        when(rolePermissionMapper.selectList(any())).thenReturn(List.of());
        when(permissionMapper.selectList(any())).thenReturn(List.of());
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        assertEquals(List.of(), service.listRoles());
    }

    @Test
    @DisplayName("权限列表映射编码、名称、分组与排序号")
    void listPermissionsMapsFields() {
        when(permissionMapper.selectList(any())).thenReturn(List.of(
                permission(1L, "activity:view", "活动查看", "活动", 1),
                permission(2L, "system:user:manage", "用户管理", "系统", 2)));

        List<PermissionVO> permissions = service.listPermissions();

        assertEquals(2, permissions.size());
        assertEquals("activity:view", permissions.get(0).getCode());
        assertEquals("活动查看", permissions.get(0).getName());
        assertEquals("活动", permissions.get(0).getGroupName());
        assertEquals(1, permissions.get(0).getSort());
        assertEquals("system:user:manage", permissions.get(1).getCode());
        assertEquals(2, permissions.get(1).getSort());
    }

    // ==================== 角色写操作 ====================

    @Test
    @DisplayName("新建角色去掉首尾空格且内置标记为0")
    void createRoleTrimsAndMarksCustom() {
        RoleSaveDTO dto = new RoleSaveDTO();
        dto.setCode("  ops_lead  ");
        dto.setName("  运营负责人  ");
        dto.setDescription("运营");
        when(roleMapper.selectCount(any())).thenReturn(0L);
        doAnswer(invocation -> {
            Role role = invocation.getArgument(0);
            role.setId(100L);
            return 1;
        }).when(roleMapper).insert(any(Role.class));

        assertEquals(100L, service.createRole(dto));
        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleMapper).insert(captor.capture());
        assertEquals("ops_lead", captor.getValue().getCode());
        assertEquals("运营负责人", captor.getValue().getName());
        assertEquals("运营", captor.getValue().getDescription());
        assertEquals(0, captor.getValue().getBuiltin());
    }

    @Test
    @DisplayName("新建角色编码重复时报资源重复")
    void createRoleDuplicateCode() {
        RoleSaveDTO dto = new RoleSaveDTO();
        dto.setCode("ops_lead");
        dto.setName("运营负责人");
        when(roleMapper.selectCount(any())).thenReturn(1L);

        assertBusiness(ResultCode.RESOURCE_DUPLICATE, "角色编码已存在", () -> service.createRole(dto));
        verify(roleMapper, never()).insert(any(Role.class));
    }

    @Test
    @DisplayName("新建角色并发唯一索引冲突转为资源重复")
    void createRoleDuplicateKeyException() {
        RoleSaveDTO dto = new RoleSaveDTO();
        dto.setCode("ops_lead");
        dto.setName("运营负责人");
        when(roleMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.insert(any(Role.class))).thenThrow(new DuplicateKeyException("dup"));

        assertBusiness(ResultCode.RESOURCE_DUPLICATE, "角色编码已存在", () -> service.createRole(dto));
    }

    @Test
    @DisplayName("修改角色只改名称与说明不改编码")
    void updateRoleKeepsCode() {
        RoleSaveDTO dto = new RoleSaveDTO();
        dto.setCode("hacker");
        dto.setName("  新名称  ");
        dto.setDescription("新说明");
        when(roleMapper.selectById(7L)).thenReturn(role(7L, "member", "旧名称", 0));

        service.updateRole(7L, dto);

        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleMapper).updateById(captor.capture());
        assertEquals(7L, captor.getValue().getId());
        assertEquals("member", captor.getValue().getCode());
        assertEquals("新名称", captor.getValue().getName());
        assertEquals("新说明", captor.getValue().getDescription());
    }

    @Test
    @DisplayName("修改不存在的角色报资源不存在")
    void updateRoleNotFound() {
        RoleSaveDTO dto = new RoleSaveDTO();
        dto.setName("新名称");
        when(roleMapper.selectById(7L)).thenReturn(null);

        assertBusiness(ResultCode.NOT_FOUND, "角色不存在", () -> service.updateRole(7L, dto));
        verify(roleMapper, never()).updateById(any(Role.class));
    }

    @Test
    @DisplayName("删除角色先清理权限关联再删除角色")
    void deleteRoleCleansPermissions() {
        when(roleMapper.selectById(7L)).thenReturn(role(7L, "member", "成员", 0));
        when(userRoleMapper.selectCount(any())).thenReturn(0L);

        service.deleteRole(7L);

        ArgumentCaptor<Wrapper<RolePermission>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(rolePermissionMapper).delete(captor.capture());
        assertEquals(List.of(7L), wrapperParams(captor.getValue()));
        verify(roleMapper).deleteById(7L);
    }

    @Test
    @DisplayName("删除内置角色被拒绝")
    void deleteBuiltinRoleRejected() {
        when(roleMapper.selectById(1L)).thenReturn(role(1L, "admin", "管理员", 1));

        assertBusiness(ResultCode.STATE_CONFLICT, "内置角色不可删除", () -> service.deleteRole(1L));
        verify(rolePermissionMapper, never()).delete(any());
        verify(roleMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("删除已分配给用户的角色被拒绝")
    void deleteAssignedRoleRejected() {
        when(roleMapper.selectById(7L)).thenReturn(role(7L, "member", "成员", 0));
        when(userRoleMapper.selectCount(any())).thenReturn(1L);

        assertBusiness(ResultCode.STATE_CONFLICT, "角色已分配给用户，无法删除", () -> service.deleteRole(7L));
        verify(rolePermissionMapper, never()).delete(any());
        verify(roleMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("删除不存在的角色报资源不存在")
    void deleteRoleNotFound() {
        when(roleMapper.selectById(7L)).thenReturn(null);

        assertBusiness(ResultCode.NOT_FOUND, "角色不存在", () -> service.deleteRole(7L));
        verify(roleMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("全量授权去重并重建关联且失效持有者缓存")
    void assignPermissionsRebuildsAndEvicts() {
        when(roleMapper.selectById(7L)).thenReturn(role(7L, "member", "成员", 0));
        when(permissionMapper.selectList(any())).thenReturn(List.of(
                permission(100L, "activity:view", "活动查看", "活动", 1),
                permission(101L, "task:view", "任务查看", "任务", 2)));
        when(userRoleMapper.selectList(any())).thenReturn(List.of(userRole(5L, 7L), userRole(6L, 7L)));

        service.assignPermissions(7L,
                Arrays.asList("activity:view", null, "activity:view", "task:view"));

        ArgumentCaptor<Wrapper<RolePermission>> deleteCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(rolePermissionMapper).delete(deleteCaptor.capture());
        assertEquals(List.of(7L), wrapperParams(deleteCaptor.getValue()));
        ArgumentCaptor<RolePermission> insertCaptor = ArgumentCaptor.forClass(RolePermission.class);
        verify(rolePermissionMapper, times(2)).insert(insertCaptor.capture());
        assertEquals(List.of(7L, 7L), insertCaptor.getAllValues().stream().map(RolePermission::getRoleId).toList());
        assertEquals(List.of(100L, 101L),
                insertCaptor.getAllValues().stream().map(RolePermission::getPermissionId).toList());
        verify(redisService).delete(ROLES_KEY + 5L);
        verify(redisService).delete(PERMS_KEY + 5L);
        verify(redisService).delete(ROLES_KEY + 6L);
        verify(redisService).delete(PERMS_KEY + 6L);
    }

    @Test
    @DisplayName("全量授权传空列表时只清空关联")
    void assignPermissionsEmptyClearsAll() {
        when(roleMapper.selectById(7L)).thenReturn(role(7L, "member", "成员", 0));
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        service.assignPermissions(7L, null);

        verify(rolePermissionMapper).delete(any());
        verify(rolePermissionMapper, never()).insert(any(RolePermission.class));
        verifyNoInteractions(permissionMapper);
    }

    @Test
    @DisplayName("授权给不存在的角色报资源不存在")
    void assignPermissionsRoleNotFound() {
        when(roleMapper.selectById(7L)).thenReturn(null);

        assertBusiness(ResultCode.NOT_FOUND, "角色不存在",
                () -> service.assignPermissions(7L, List.of("activity:view")));
        verify(rolePermissionMapper, never()).delete(any());
    }

    @Test
    @DisplayName("修改管理员角色的权限被拒绝")
    void assignPermissionsAdminRejected() {
        when(roleMapper.selectById(1L)).thenReturn(role(1L, "admin", "管理员", 1));

        assertBusiness(ResultCode.STATE_CONFLICT, "内置管理员角色的权限不可修改",
                () -> service.assignPermissions(1L, List.of("activity:view")));
        verify(rolePermissionMapper, never()).delete(any());
        verifyNoInteractions(permissionMapper);
    }

    @Test
    @DisplayName("授权包含无效权限编码被拒绝")
    void assignPermissionsInvalidCodeRejected() {
        when(roleMapper.selectById(7L)).thenReturn(role(7L, "member", "成员", 0));
        when(permissionMapper.selectList(any())).thenReturn(List.of(
                permission(100L, "activity:view", "活动查看", "活动", 1)));

        assertBusiness(ResultCode.PARAM_ERROR, "存在无效的权限编码",
                () -> service.assignPermissions(7L, List.of("activity:view", "not:exists")));
        verify(rolePermissionMapper, never()).delete(any());
        verify(rolePermissionMapper, never()).insert(any(RolePermission.class));
    }

    // ==================== 用户分页与新建 ====================

    @Test
    @DisplayName("分页查询用户补齐角色并传递关键词与状态参数")
    void pageUsersMapsRolesAndFilters() {
        User alice = user(1L, "alice", "Alice", 1, LocalDateTime.of(2025, 1, 1, 10, 0));
        User bob = user(2L, "bob", "Bob", 1, LocalDateTime.of(2025, 1, 2, 10, 0));
        Page<User> page = new Page<>(1, 10);
        page.setRecords(List.of(alice, bob));
        page.setTotal(2L);
        when(userMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(
                userRole(1L, 10L), userRole(1L, 11L), userRole(2L, 10L)));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(
                role(10L, "admin", "管理员", 1), role(11L, "member", "成员", 0)));

        PageVO<UserAdminVO> result = service.pageUsers(new PageQuery(), " 张 ", 0);

        assertEquals(2, result.getTotal());
        assertEquals(1, result.getPage());
        assertEquals(10, result.getSize());
        UserAdminVO first = result.getRecords().get(0);
        assertEquals(1L, first.getId());
        assertEquals("alice", first.getUsername());
        assertEquals("Alice", first.getNickname());
        assertEquals(List.of(10L, 11L), first.getRoleIds());
        assertEquals(List.of("admin", "member"), first.getRoleCodes());
        assertEquals(List.of("管理员", "成员"), first.getRoleNames());
        assertEquals(LocalDateTime.of(2025, 1, 1, 10, 0), first.getCreateTime());
        assertEquals(List.of(10L), result.getRecords().get(1).getRoleIds());
        verify(roleMapper).selectBatchIds(List.of(10L, 11L));

        ArgumentCaptor<Wrapper<User>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userMapper).selectPage(any(Page.class), captor.capture());
        List<Object> params = wrapperParams(captor.getValue());
        assertTrue(params.contains("%张%"));
        assertTrue(params.contains(0));
    }

    @Test
    @DisplayName("分页结果为空时返回空记录并保留总数")
    void pageUsersEmptyRecords() {
        Page<User> page = new Page<>(2, 10);
        page.setRecords(List.of());
        page.setTotal(5L);
        when(userMapper.selectPage(any(Page.class), any())).thenReturn(page);

        PageVO<UserAdminVO> result = service.pageUsers(new PageQuery(), null, null);

        assertEquals(List.of(), result.getRecords());
        assertEquals(5, result.getTotal());
        assertEquals(2, result.getPage());
        verify(userRoleMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("用户没有角色时角色字段为空列表")
    void pageUsersUserWithoutRoles() {
        Page<User> page = new Page<>(1, 10);
        page.setRecords(List.of(user(1L, "alice", "Alice", 1, LocalDateTime.now())));
        page.setTotal(1L);
        when(userMapper.selectPage(any(Page.class), any())).thenReturn(page);
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        UserAdminVO vo = service.pageUsers(new PageQuery(), null, null).getRecords().get(0);

        assertEquals(List.of(), vo.getRoleIds());
        assertEquals(List.of(), vo.getRoleCodes());
        assertEquals(List.of(), vo.getRoleNames());
        verify(roleMapper, never()).selectBatchIds(any());
    }

    @Test
    @DisplayName("关键词为空白时不拼接模糊查询条件")
    void pageUsersBlankKeywordIgnored() {
        Page<User> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0L);
        when(userMapper.selectPage(any(Page.class), any())).thenReturn(page);

        service.pageUsers(new PageQuery(), "   ", null);

        ArgumentCaptor<Wrapper<User>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userMapper).selectPage(any(Page.class), captor.capture());
        assertEquals(List.of(), wrapperParams(captor.getValue()));
    }

    @Test
    @DisplayName("新建用户成功写入BCrypt密码与默认昵称")
    void createUserHashesPasswordAndDefaultsNickname() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(List.of(10L));
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));
        doAnswer(invocation -> {
            User user = invocation.getArgument(0);
            user.setId(100L);
            return 1;
        }).when(userMapper).insert(any(User.class));

        assertEquals(100L, service.createUser(dto));

        ArgumentCaptor<User> userCaptor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(userCaptor.capture());
        User saved = userCaptor.getValue();
        assertEquals("alice", saved.getUsername());
        assertEquals("alice", saved.getNickname());
        assertEquals(1, saved.getStatus());
        assertNotEquals("abc12345", saved.getPassword());
        assertTrue(BCrypt.checkpw("abc12345", saved.getPassword()));
        ArgumentCaptor<UserRole> roleCaptor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleMapper).insert(roleCaptor.capture());
        assertEquals(100L, roleCaptor.getValue().getUserId());
        assertEquals(10L, roleCaptor.getValue().getRoleId());
    }

    @Test
    @DisplayName("新建用户昵称去除首尾空格")
    void createUserTrimsNickname() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setNickname("  小明  ");
        dto.setRoleIds(List.of(10L));
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));

        service.createUser(dto);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        assertEquals("小明", captor.getValue().getNickname());
    }

    @Test
    @DisplayName("新建禁用账号且昵称空白时状态为0并使用用户名作昵称")
    void createUserDisabledWithoutNickname() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("carol");
        dto.setPassword("cipher");
        dto.setNickname("   ");
        dto.setRoleIds(List.of(10L));
        dto.setStatus(0);
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));

        service.createUser(dto);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        assertEquals(0, captor.getValue().getStatus());
        assertEquals("carol", captor.getValue().getNickname());
    }

    @Test
    @DisplayName("新建用户角色列表为null时被拒绝")
    void createUserWithNullRoleIds() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(null);
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);

        assertBusiness(ResultCode.PARAM_ERROR, "请至少选择一个角色", () -> service.createUser(dto));
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("新建用户用户名重复被拒绝")
    void createUserDuplicateUsername() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(List.of(10L));
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(1L);

        assertBusiness(ResultCode.RESOURCE_DUPLICATE, "用户名已被占用", () -> service.createUser(dto));
        verify(userMapper, never()).insert(any(User.class));
        verify(roleMapper, never()).selectBatchIds(any());
    }

    @Test
    @DisplayName("新建用户唯一索引冲突转为用户名占用")
    void createUserDuplicateKeyException() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(List.of(10L));
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));
        when(userMapper.insert(any(User.class))).thenThrow(new DuplicateKeyException("dup"));

        assertBusiness(ResultCode.RESOURCE_DUPLICATE, "用户名已被占用", () -> service.createUser(dto));
        verify(userRoleMapper, never()).insert(any(UserRole.class));
    }

    @Test
    @DisplayName("新建用户未选择角色被拒绝")
    void createUserWithoutRoles() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(List.of());
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);

        assertBusiness(ResultCode.PARAM_ERROR, "请至少选择一个角色", () -> service.createUser(dto));
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("新建用户所选角色不存在被拒绝")
    void createUserWithInvalidRole() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(Arrays.asList(10L, 11L));
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));

        assertBusiness(ResultCode.PARAM_ERROR, "存在无效的角色", () -> service.createUser(dto));
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("新建用户状态非法被拒绝")
    void createUserWithIllegalStatus() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(List.of(10L));
        dto.setStatus(2);
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));

        assertBusiness(ResultCode.PARAM_ERROR, "账号状态只能为 0 或 1", () -> service.createUser(dto));
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("新建用户密码长度不合规被拒绝")
    void createUserWithShortPassword() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(List.of(10L));
        when(loginCryptoService.decrypt("cipher")).thenReturn("1234567");

        assertBusiness(ResultCode.PARAM_ERROR, "密码长度需为 8-20 位", () -> service.createUser(dto));
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("新建用户密码缺少字母或数字被拒绝")
    void createUserWithWeakPassword() {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername("alice");
        dto.setPassword("cipher");
        dto.setRoleIds(List.of(10L));
        when(loginCryptoService.decrypt("cipher")).thenReturn("12345678");

        assertBusiness(ResultCode.PARAM_ERROR, "密码需同时包含字母和数字", () -> service.createUser(dto));
        verify(userMapper, never()).insert(any(User.class));
    }

    // ==================== 用户角色/状态/密码/删除 ====================

    @Test
    @DisplayName("替换用户角色时去重后重建关联并失效缓存")
    void assignUserRolesRebuildsAndEvicts() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("member");

        service.assignUserRoles(5L, Arrays.asList(20L, 20L, null), 1L);

        ArgumentCaptor<Wrapper<UserRole>> deleteCaptor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userRoleMapper).delete(deleteCaptor.capture());
        assertEquals(List.of(5L), wrapperParams(deleteCaptor.getValue()));
        ArgumentCaptor<UserRole> insertCaptor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleMapper).insert(insertCaptor.capture());
        assertEquals(5L, insertCaptor.getValue().getUserId());
        assertEquals(20L, insertCaptor.getValue().getRoleId());
        verify(redisService).delete(ROLES_KEY + 5L);
        verify(redisService).delete(PERMS_KEY + 5L);
        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
    }

    @Test
    @DisplayName("修改自己的角色被拒绝")
    void assignUserRolesToSelfRejected() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));

        assertBusiness(ResultCode.PRECONDITION_FAILED, "不能修改自己的角色",
                () -> service.assignUserRoles(5L, List.of(20L), 5L));
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    @DisplayName("修改不存在用户的角色报资源不存在")
    void assignUserRolesUserNotFound() {
        when(userMapper.selectById(5L)).thenReturn(null);

        assertBusiness(ResultCode.NOT_FOUND, "用户不存在",
                () -> service.assignUserRoles(5L, List.of(20L), 1L));
    }

    @Test
    @DisplayName("替换角色时角色列表为空被拒绝")
    void assignUserRolesWithoutRoles() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));

        assertBusiness(ResultCode.PARAM_ERROR, "请至少选择一个角色",
                () -> service.assignUserRoles(5L, List.of(), 1L));
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    @DisplayName("替换角色时包含无效角色被拒绝")
    void assignUserRolesWithInvalidRole() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));

        assertBusiness(ResultCode.PARAM_ERROR, "存在无效的角色",
                () -> service.assignUserRoles(5L, Arrays.asList(20L, 21L), 1L));
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    @DisplayName("取消唯一启用管理员的管理员角色被拒绝")
    void assignUserRolesLastAdminRejected() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of());

        assertBusiness(ResultCode.PRECONDITION_FAILED, "系统至少保留一名启用中的管理员",
                () -> service.assignUserRoles(5L, List.of(20L), 1L));
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    @DisplayName("取消管理员角色时存在其他管理员则放行")
    void assignUserRolesWithOtherAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of(9L));

        service.assignUserRoles(5L, List.of(20L), 1L);

        verify(userRoleMapper).delete(any());
        verify(userRoleMapper).insert(any(UserRole.class));
        verify(redisService).delete(ROLES_KEY + 5L);
        verify(redisService).delete(PERMS_KEY + 5L);
    }

    @Test
    @DisplayName("保留管理员角色时跳过最后管理员校验")
    void assignUserRolesKeepsAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(1L, "admin", "管理员", 1)));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");

        service.assignUserRoles(5L, List.of(1L), 1L);

        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
        verify(userRoleMapper).delete(any());
        verify(userRoleMapper).insert(any(UserRole.class));
        verify(redisService).delete(ROLES_KEY + 5L);
    }

    @Test
    @DisplayName("最后管理员查询返回null时仍拒绝操作")
    void assignUserRolesLastAdminCheckNull() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(null);

        assertBusiness(ResultCode.PRECONDITION_FAILED, "系统至少保留一名启用中的管理员",
                () -> service.assignUserRoles(5L, List.of(20L), 1L));
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    @DisplayName("目标账号已禁用时跳过最后管理员校验")
    void assignUserRolesSkipsDisabledUser() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 0, LocalDateTime.now()));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");

        service.assignUserRoles(5L, List.of(20L), 1L);

        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
        verify(userRoleMapper).delete(any());
        verify(userRoleMapper).insert(any(UserRole.class));
    }

    @Test
    @DisplayName("按编码追加角色并失效缓存")
    void addUserRoleByCodeInsertsAndEvicts() {
        when(roleMapper.selectOne(any())).thenReturn(role(10L, "member", "成员", 0));
        when(userRoleMapper.selectCount(any())).thenReturn(0L);

        service.addUserRoleByCode(5L, "member");

        ArgumentCaptor<UserRole> captor = ArgumentCaptor.forClass(UserRole.class);
        verify(userRoleMapper).insert(captor.capture());
        assertEquals(5L, captor.getValue().getUserId());
        assertEquals(10L, captor.getValue().getRoleId());
        verify(redisService).delete(ROLES_KEY + 5L);
        verify(redisService).delete(PERMS_KEY + 5L);
    }

    @Test
    @DisplayName("按编码追加已拥有的角色时保持幂等")
    void addUserRoleByCodeIdempotent() {
        when(roleMapper.selectOne(any())).thenReturn(role(10L, "member", "成员", 0));
        when(userRoleMapper.selectCount(any())).thenReturn(1L);

        service.addUserRoleByCode(5L, "member");

        verify(userRoleMapper, never()).insert(any(UserRole.class));
        verify(redisService, never()).delete(anyString());
    }

    @Test
    @DisplayName("按编码追加角色时角色不存在报服务端错误")
    void addUserRoleByCodeRoleMissing() {
        when(roleMapper.selectOne(any())).thenReturn(null);

        assertBusiness(ResultCode.SERVER_ERROR, "默认角色不存在：member",
                () -> service.addUserRoleByCode(5L, "member"));
        verify(userRoleMapper, never()).insert(any(UserRole.class));
    }

    @Test
    @DisplayName("禁用普通用户并吊销全部token")
    void updateUserStatusDisablesUser() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("member");

        service.updateUserStatus(5L, 0, 1L);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(5L, captor.getValue().getId());
        assertEquals(0, captor.getValue().getStatus());
        verify(tokenService).revokeAll(5L);
        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
    }

    @Test
    @DisplayName("禁用唯一启用管理员被拒绝")
    void updateUserStatusLastAdminRejected() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of());

        assertBusiness(ResultCode.PRECONDITION_FAILED, "系统至少保留一名启用中的管理员",
                () -> service.updateUserStatus(5L, 0, 1L));
        verify(userMapper, never()).updateById(any(User.class));
        verify(tokenService, never()).revokeAll(any());
    }

    @Test
    @DisplayName("禁用管理员时存在其他管理员则放行")
    void updateUserStatusAdminWithOtherAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of(9L));

        service.updateUserStatus(5L, 0, 1L);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(0, captor.getValue().getStatus());
        verify(tokenService).revokeAll(5L);
    }

    @Test
    @DisplayName("启用账号时更新状态且不吊销token")
    void updateUserStatusEnablesUser() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 0, LocalDateTime.now()));

        service.updateUserStatus(5L, 1, 2L);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(1, captor.getValue().getStatus());
        verify(tokenService, never()).revokeAll(any());
        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
    }

    @Test
    @DisplayName("禁用已禁用账号时直接更新并吊销token")
    void updateUserStatusDisableDisabledUser() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 0, LocalDateTime.now()));

        service.updateUserStatus(5L, 0, 1L);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(0, captor.getValue().getStatus());
        verify(tokenService).revokeAll(5L);
        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
    }

    @Test
    @DisplayName("修改自己的账号状态被拒绝")
    void updateUserStatusSelfRejected() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));

        assertBusiness(ResultCode.PRECONDITION_FAILED, "不能修改自己的账号状态",
                () -> service.updateUserStatus(5L, 0, 5L));
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    @DisplayName("修改账号状态为非法值被拒绝")
    void updateUserStatusIllegalStatus() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));

        assertBusiness(ResultCode.PARAM_ERROR, "账号状态只能为 0 或 1",
                () -> service.updateUserStatus(5L, 2, 1L));
        assertBusiness(ResultCode.PARAM_ERROR, "账号状态只能为 0 或 1",
                () -> service.updateUserStatus(5L, null, 1L));
        verify(userMapper, never()).updateById(any(User.class));
        verify(tokenService, never()).revokeAll(any());
    }

    @Test
    @DisplayName("修改不存在用户的状态报资源不存在")
    void updateUserStatusUserNotFound() {
        when(userMapper.selectById(5L)).thenReturn(null);

        assertBusiness(ResultCode.NOT_FOUND, "用户不存在",
                () -> service.updateUserStatus(5L, 0, 1L));
    }

    @Test
    @DisplayName("重置密码写入BCrypt密文并吊销token")
    void resetPasswordHashesAndRevokes() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(loginCryptoService.decrypt("cipher")).thenReturn("newPass123");

        service.resetPassword(5L, "cipher");

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(5L, captor.getValue().getId());
        assertNotEquals("newPass123", captor.getValue().getPassword());
        assertTrue(BCrypt.checkpw("newPass123", captor.getValue().getPassword()));
        verify(tokenService).revokeAll(5L);
    }

    @Test
    @DisplayName("重置密码不合规被拒绝")
    void resetPasswordWithWeakPassword() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(loginCryptoService.decrypt("cipher")).thenReturn("1234567");

        assertBusiness(ResultCode.PARAM_ERROR, "密码长度需为 8-20 位",
                () -> service.resetPassword(5L, "cipher"));
        verify(userMapper, never()).updateById(any(User.class));
        verify(tokenService, never()).revokeAll(any());
    }

    @Test
    @DisplayName("重置不存在用户的密码报资源不存在")
    void resetPasswordUserNotFound() {
        when(userMapper.selectById(5L)).thenReturn(null);

        assertBusiness(ResultCode.NOT_FOUND, "用户不存在",
                () -> service.resetPassword(5L, "cipher"));
        verifyNoInteractions(loginCryptoService);
    }

    @Test
    @DisplayName("删除用户清理角色关联并吊销token")
    void deleteUserCleansRelationsAndRevokes() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("member");

        service.deleteUser(5L, 1L);

        ArgumentCaptor<Wrapper<UserRole>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(userRoleMapper).delete(captor.capture());
        assertEquals(List.of(5L), wrapperParams(captor.getValue()));
        verify(userMapper).deleteById(5L);
        verify(tokenService).revokeAll(5L);
        verify(redisService).delete(ROLES_KEY + 5L);
        verify(redisService).delete(PERMS_KEY + 5L);
    }

    @Test
    @DisplayName("删除自己被拒绝")
    void deleteUserSelfRejected() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));

        assertBusiness(ResultCode.PRECONDITION_FAILED, "不能删除自己",
                () -> service.deleteUser(5L, 5L));
        verify(userMapper, never()).deleteById(anyLong());
    }

    @Test
    @DisplayName("删除唯一启用管理员被拒绝")
    void deleteUserLastAdminRejected() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of());

        assertBusiness(ResultCode.PRECONDITION_FAILED, "系统至少保留一名启用中的管理员",
                () -> service.deleteUser(5L, 1L));
        verify(userMapper, never()).deleteById(anyLong());
        verify(tokenService, never()).revokeAll(any());
    }

    @Test
    @DisplayName("删除启用管理员时存在其他管理员则放行")
    void deleteUserAdminWithOtherAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 1, LocalDateTime.now()));
        when(redisService.get(ROLES_KEY + 5L)).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of(9L));

        service.deleteUser(5L, 1L);

        verify(userMapper).deleteById(5L);
        verify(tokenService).revokeAll(5L);
        verify(redisService).delete(ROLES_KEY + 5L);
        verify(redisService).delete(PERMS_KEY + 5L);
    }

    @Test
    @DisplayName("删除已禁用管理员时跳过最后管理员校验")
    void deleteUserDisabledAdminSkipped() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", "Bob", 0, LocalDateTime.now()));

        service.deleteUser(5L, 1L);

        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
        verify(userMapper).deleteById(5L);
        verify(tokenService).revokeAll(5L);
    }

    @Test
    @DisplayName("删除不存在用户报资源不存在")
    void deleteUserNotFound() {
        when(userMapper.selectById(5L)).thenReturn(null);

        assertBusiness(ResultCode.NOT_FOUND, "用户不存在", () -> service.deleteUser(5L, 1L));
        verify(userMapper, never()).deleteById(anyLong());
    }

    // ==================== 辅助方法 ====================

    private void assertBusiness(ResultCode expectedCode, String expectedMessage, Executable executable) {
        BusinessException exception = assertThrows(BusinessException.class, executable);
        assertEquals(expectedCode.getCode(), exception.getCode());
        assertEquals(expectedMessage, exception.getMessage());
    }

    private List<Object> wrapperParams(Wrapper<?> wrapper) {
        AbstractWrapper<?, ?, ?> abstractWrapper = (AbstractWrapper<?, ?, ?>) wrapper;
        // MyBatis-Plus 3.5.7 的参数值在生成 SQL 片段时才惰性写入，先触发一次
        abstractWrapper.getSqlSegment();
        return new ArrayList<>(abstractWrapper.getParamNameValuePairs().values());
    }

    private Role role(Long id, String code, String name, Integer builtin) {
        Role role = new Role();
        role.setId(id);
        role.setCode(code);
        role.setName(name);
        role.setBuiltin(builtin);
        return role;
    }

    private Permission permission(Long id, String code, String name, String groupName, Integer sort) {
        Permission permission = new Permission();
        permission.setId(id);
        permission.setCode(code);
        permission.setName(name);
        permission.setGroupName(groupName);
        permission.setSort(sort);
        return permission;
    }

    private User user(Long id, String username, String nickname, Integer status, LocalDateTime createTime) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setNickname(nickname);
        user.setStatus(status);
        user.setCreateTime(createTime);
        return user;
    }

    private UserRole userRole(Long userId, Long roleId) {
        UserRole userRole = new UserRole();
        userRole.setUserId(userId);
        userRole.setRoleId(roleId);
        return userRole;
    }

    private RolePermission rolePermission(Long roleId, Long permissionId) {
        RolePermission rolePermission = new RolePermission();
        rolePermission.setRoleId(roleId);
        rolePermission.setPermissionId(permissionId);
        return rolePermission;
    }
}
