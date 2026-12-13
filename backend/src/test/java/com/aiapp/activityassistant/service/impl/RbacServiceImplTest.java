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
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：RBAC 角色/权限查询缓存、角色管理、后台用户管理的分支与异常路径。
 *
 * <p>5 个 Mapper、Redis、Token、登录解密全部 Mock，不依赖数据库与 Redis。</p>
 *
 * <p>已知缺陷（按当前实现固化，未修复）：{@code role.code} 是普通唯一索引，
 * 而角色走逻辑删除，删除自定义角色后其编码仍占用唯一索引，
 * 再次创建同编码时查重（自动追加 deleted=0）查不到，最终由唯一索引抛出重复提示。</p>
 */
@ExtendWith(MockitoExtension.class)
class RbacServiceImplTest {

    private static final Long USER_ID = 7L;
    private static final Long CURRENT_USER_ID = 1L;
    private static final String ROLES_KEY = "rbac:roles:7";
    private static final String PERMS_KEY = "rbac:perms:7";
    private static final Duration TTL = Duration.ofMinutes(30);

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

    @BeforeEach
    void setUp() {
        service = new RbacServiceImpl(roleMapper, permissionMapper, userRoleMapper,
                rolePermissionMapper, userMapper, loginCryptoService, tokenService, redisService);
    }

    // ==================== 权限查询 ====================

    @Test
    @DisplayName("角色码缓存命中时直接返回，不回查数据库")
    void listRoleCodesReturnsCachedCodes() {
        when(redisService.get(ROLES_KEY)).thenReturn("admin,member");

        List<String> codes = service.listRoleCodes(USER_ID);

        assertEquals(List.of("admin", "member"), codes);
        verifyNoInteractions(roleMapper);
    }

    @Test
    @DisplayName("角色码缓存未命中时回源查询，并以逗号拼接写入缓存")
    void listRoleCodesQueriesAndCachesJoinedString() {
        when(roleMapper.selectRoleCodesByUserId(USER_ID)).thenReturn(List.of("admin", "member"));

        List<String> codes = service.listRoleCodes(USER_ID);

        assertEquals(List.of("admin", "member"), codes);
        verify(redisService).set(ROLES_KEY, "admin,member", TTL);
    }

    @Test
    @DisplayName("数据库返回 null 角色码时按空列表处理，缓存空字符串")
    void listRoleCodesTurnsNullIntoEmptyList() {
        when(roleMapper.selectRoleCodesByUserId(USER_ID)).thenReturn(null);

        List<String> codes = service.listRoleCodes(USER_ID);

        assertNotNull(codes);
        assertTrue(codes.isEmpty());
        verify(redisService).set(ROLES_KEY, "", TTL);
    }

    @Test
    @DisplayName("缓存值为空字符串时返回空列表，不回查数据库")
    void listRoleCodesHandlesEmptyCachedString() {
        when(redisService.get(ROLES_KEY)).thenReturn("");

        List<String> codes = service.listRoleCodes(USER_ID);

        assertTrue(codes.isEmpty());
        verifyNoInteractions(roleMapper);
    }

    @Test
    @DisplayName("读取缓存抛异常时清除该 key 并回源查询")
    void listRoleCodesFallsBackWhenCacheReadFails() {
        when(redisService.get(ROLES_KEY)).thenThrow(new IllegalStateException("缓存格式错误"));
        when(roleMapper.selectRoleCodesByUserId(USER_ID)).thenReturn(List.of("member"));

        List<String> codes = service.listRoleCodes(USER_ID);

        assertEquals(List.of("member"), codes);
        verify(redisService).delete(ROLES_KEY);
    }

    @Test
    @DisplayName("角色名称按角色 ID 升序返回")
    void listRoleNamesSortedById() {
        when(userRoleMapper.selectList(any())).thenReturn(List.of(
                userRole(USER_ID, 20L), userRole(USER_ID, 10L)));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(
                role(20L, "member", "成员", 0), role(10L, "admin", "管理员", 1)));

        List<String> names = service.listRoleNames(USER_ID);

        assertEquals(List.of("管理员", "成员"), names);
    }

    @Test
    @DisplayName("用户没有任何角色时名称返回空列表，且不查角色表")
    void listRoleNamesEmptyWhenNoRoles() {
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        List<String> names = service.listRoleNames(USER_ID);

        assertTrue(names.isEmpty());
        verify(roleMapper, never()).selectBatchIds(any());
    }

    @Test
    @DisplayName("admin 角色返回全量权限，不查角色权限关联")
    void listPermissionCodesAdminGetsAll() {
        when(redisService.get(ROLES_KEY)).thenReturn("admin");
        when(permissionMapper.selectList(any())).thenReturn(List.of(
                permission(1L, "activity:view"), permission(2L, "task:view"), permission(3L, "system:user:manage")));

        List<String> codes = service.listPermissionCodes(USER_ID);

        assertEquals(List.of("activity:view", "task:view", "system:user:manage"), codes);
        verify(permissionMapper, never()).selectPermissionCodesByUserId(any());
        verify(redisService).set(PERMS_KEY, "activity:view,task:view,system:user:manage", TTL);
    }

    @Test
    @DisplayName("非 admin 角色按用户查询权限，并写入权限缓存")
    void listPermissionCodesNonAdminUsesUserQuery() {
        when(redisService.get(ROLES_KEY)).thenReturn("member");
        when(permissionMapper.selectPermissionCodesByUserId(USER_ID)).thenReturn(List.of("activity:view"));

        List<String> codes = service.listPermissionCodes(USER_ID);

        assertEquals(List.of("activity:view"), codes);
        verify(redisService).set(PERMS_KEY, "activity:view", TTL);
    }

    @Test
    @DisplayName("权限缓存命中时返回缓存值，不再查库也不再查角色码")
    void listPermissionCodesReturnsCached() {
        when(redisService.get(PERMS_KEY)).thenReturn("activity:view,task:view");

        List<String> codes = service.listPermissionCodes(USER_ID);

        assertEquals(List.of("activity:view", "task:view"), codes);
        verifyNoInteractions(permissionMapper);
        verify(redisService, never()).get(ROLES_KEY);
    }

    @Test
    @DisplayName("用户权限查询返回 null 时按空列表处理，不抛 NPE")
    void listPermissionCodesTurnsNullIntoEmptyList() {
        when(redisService.get(ROLES_KEY)).thenReturn("member");
        when(permissionMapper.selectPermissionCodesByUserId(USER_ID)).thenReturn(null);

        List<String> codes = service.listPermissionCodes(USER_ID);

        assertTrue(codes.isEmpty());
        verify(redisService).set(PERMS_KEY, "", TTL);
    }

    // ==================== 角色管理 ====================

    @Test
    @DisplayName("角色列表聚合权限码与使用人数")
    void listRolesAggregatesPermissionsAndUserCount() {
        when(roleMapper.selectList(any())).thenReturn(List.of(
                role(10L, "admin", "管理员", 1), role(20L, "member", "成员", 0)));
        when(rolePermissionMapper.selectList(any())).thenReturn(List.of(
                rolePermission(10L, 100L), rolePermission(20L, 101L), rolePermission(20L, 102L)));
        when(permissionMapper.selectList(any())).thenReturn(List.of(
                permission(100L, "system:user:manage"), permission(101L, "activity:view"), permission(102L, "task:view")));
        when(userRoleMapper.selectList(any())).thenReturn(List.of(
                userRole(1L, 10L), userRole(2L, 20L), userRole(3L, 20L)));

        List<RoleVO> roles = service.listRoles();

        assertEquals(2, roles.size());
        assertEquals("admin", roles.get(0).getCode());
        assertEquals(List.of("system:user:manage"), roles.get(0).getPermissionCodes());
        assertEquals(Long.valueOf(1L), roles.get(0).getUserCount());
        assertEquals(List.of("activity:view", "task:view"), roles.get(1).getPermissionCodes());
        assertEquals("成员", roles.get(1).getName());
        assertEquals(Long.valueOf(2L), roles.get(1).getUserCount());
    }

    @Test
    @DisplayName("角色无授权无用户时返回空集合与 0，权限关联指向已删权限时忽略")
    void listRolesHandlesMissingPermissionAndNoUser() {
        when(roleMapper.selectList(any())).thenReturn(List.of(role(10L, "guest", "访客", 0)));
        when(rolePermissionMapper.selectList(any())).thenReturn(List.of(rolePermission(10L, 999L)));
        when(permissionMapper.selectList(any())).thenReturn(List.of(permission(100L, "activity:view")));
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        RoleVO vo = service.listRoles().get(0);

        assertNotNull(vo.getPermissionCodes());
        assertTrue(vo.getPermissionCodes().isEmpty());
        assertEquals(Long.valueOf(0L), vo.getUserCount());
    }

    @Test
    @DisplayName("权限列表逐字段映射为 VO")
    void listPermissionsMapsFields() {
        when(permissionMapper.selectList(any())).thenReturn(List.of(permission(100L, "activity:view")));

        PermissionVO vo = service.listPermissions().get(0);

        assertEquals("activity:view", vo.getCode());
        assertEquals("activity:view", vo.getName());
        assertEquals("活动管理", vo.getGroupName());
        assertEquals(Integer.valueOf(1), vo.getSort());
    }

    @Test
    @DisplayName("新建角色成功：编码与名称去空格，默认非内置")
    void createRoleTrimsAndDefaultsNotBuiltin() {
        RoleSaveDTO dto = roleDto("  auditor  ", " 审计员 ");
        dto.setDescription("只读角色");
        when(roleMapper.selectCount(any())).thenReturn(0L);
        doAnswer(invocation -> {
            Role saved = invocation.getArgument(0);
            saved.setId(55L);
            return 1;
        }).when(roleMapper).insert(any(Role.class));

        Long id = service.createRole(dto);

        assertEquals(Long.valueOf(55L), id);
        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleMapper).insert(captor.capture());
        assertEquals("auditor", captor.getValue().getCode());
        assertEquals("审计员", captor.getValue().getName());
        assertEquals("只读角色", captor.getValue().getDescription());
        assertEquals(Integer.valueOf(0), captor.getValue().getBuiltin());
    }

    @Test
    @DisplayName("新建角色编码重复时抛出 1011，不执行插入")
    void createRoleRejectsDuplicateCode() {
        when(roleMapper.selectCount(any())).thenReturn(1L);

        BusinessException ex = assertBiz(() -> service.createRole(roleDto("auditor", "审计员")));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), ex.getCode());
        assertEquals("角色编码已存在", ex.getMessage());
        verify(roleMapper, never()).insert(any(Role.class));
    }

    @Test
    @DisplayName("新建角色并发撞唯一索引时转换为同样的重复提示")
    void createRoleTranslatesDuplicateKeyOnInsert() {
        when(roleMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.insert(any(Role.class))).thenThrow(new DuplicateKeyException("uk_code"));

        BusinessException ex = assertBiz(() -> service.createRole(roleDto("auditor", "审计员")));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), ex.getCode());
        assertEquals("角色编码已存在", ex.getMessage());
    }

    @Test
    @DisplayName("修改角色只更新名称与说明，编码保持原值")
    void updateRoleKeepsCode() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "auditor", "审计员", 0));
        RoleSaveDTO dto = roleDto("hacker", " 高级审计员 ");
        dto.setDescription("新说明");

        service.updateRole(10L, dto);

        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleMapper).updateById(captor.capture());
        assertEquals("auditor", captor.getValue().getCode());
        assertEquals("高级审计员", captor.getValue().getName());
        assertEquals("新说明", captor.getValue().getDescription());
    }

    @Test
    @DisplayName("修改不存在的角色抛出 404，不执行更新")
    void updateRoleNotFound() {
        when(roleMapper.selectById(any())).thenReturn(null);

        BusinessException ex = assertBiz(() -> service.updateRole(10L, roleDto("auditor", "审计员")));

        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
        assertEquals("角色不存在", ex.getMessage());
        verify(roleMapper, never()).updateById(any(Role.class));
    }

    @Test
    @DisplayName("删除角色先清理权限关联，再删除角色本身")
    void deleteRoleRemovesPermissionLinksFirst() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "auditor", "审计员", 0));
        when(userRoleMapper.selectCount(any())).thenReturn(0L);

        service.deleteRole(10L);

        InOrder order = inOrder(rolePermissionMapper, roleMapper);
        order.verify(rolePermissionMapper).delete(any());
        order.verify(roleMapper).deleteById(10L);
    }

    @Test
    @DisplayName("内置角色不可删除，抛出 1010 且不做任何删除")
    void deleteRoleRejectsBuiltin() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "admin", "管理员", 1));

        BusinessException ex = assertBiz(() -> service.deleteRole(10L));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), ex.getCode());
        assertEquals("内置角色不可删除", ex.getMessage());
        verify(rolePermissionMapper, never()).delete(any());
        verify(roleMapper, never()).deleteById(any());
    }

    @Test
    @DisplayName("角色已分配给用户时不可删除，抛出 1010")
    void deleteRoleRejectsAssignedRole() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "auditor", "审计员", 0));
        when(userRoleMapper.selectCount(any())).thenReturn(2L);

        BusinessException ex = assertBiz(() -> service.deleteRole(10L));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), ex.getCode());
        assertEquals("角色已分配给用户，无法删除", ex.getMessage());
        verify(rolePermissionMapper, never()).delete(any());
        verify(roleMapper, never()).deleteById(any());
    }

    @Test
    @DisplayName("删除不存在的角色抛出 404")
    void deleteRoleNotFound() {
        when(roleMapper.selectById(any())).thenReturn(null);

        BusinessException ex = assertBiz(() -> service.deleteRole(10L));

        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
        assertEquals("角色不存在", ex.getMessage());
    }

    @Test
    @DisplayName("角色授权全量替换，并失效持有该角色的全部用户缓存")
    void assignPermissionsReplacesAndEvictsUsers() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "auditor", "审计员", 0));
        when(permissionMapper.selectList(any())).thenReturn(List.of(
                permission(100L, "activity:view"), permission(101L, "task:view")));
        when(userRoleMapper.selectList(any())).thenReturn(List.of(
                userRole(1L, 10L), userRole(2L, 10L), userRole(3L, 10L)));

        service.assignPermissions(10L, List.of("activity:view", "task:view"));

        verify(rolePermissionMapper).delete(any());
        verify(rolePermissionMapper, times(2)).insert(any(RolePermission.class));
        verify(redisService).delete("rbac:roles:1");
        verify(redisService).delete("rbac:perms:1");
        verify(redisService).delete("rbac:roles:3");
        verify(redisService).delete("rbac:perms:3");
        verify(redisService, times(6)).delete(anyString());
    }

    @Test
    @DisplayName("admin 角色权限不可修改，抛出 1010 且不删除旧授权")
    void assignPermissionsRejectsAdminRole() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "admin", "管理员", 1));

        BusinessException ex = assertBiz(() -> service.assignPermissions(10L, List.of("activity:view")));

        assertEquals(ResultCode.STATE_CONFLICT.getCode(), ex.getCode());
        assertEquals("内置管理员角色的权限不可修改", ex.getMessage());
        verify(rolePermissionMapper, never()).delete(any());
    }

    @Test
    @DisplayName("存在无效权限编码时先报错，旧授权不被删除")
    void assignPermissionsRejectsInvalidCodeBeforeDelete() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "auditor", "审计员", 0));
        when(permissionMapper.selectList(any())).thenReturn(List.of(permission(100L, "activity:view")));

        BusinessException ex = assertBiz(() -> service.assignPermissions(10L, List.of("activity:view", "not:exist")));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), ex.getCode());
        assertEquals("存在无效的权限编码", ex.getMessage());
        verify(rolePermissionMapper, never()).delete(any());
    }

    @Test
    @DisplayName("授权列表中的 null 与重复编码自动去重，按去重后数量插入")
    void assignPermissionsDeduplicatesCodes() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "auditor", "审计员", 0));
        when(permissionMapper.selectList(any())).thenReturn(List.of(permission(100L, "activity:view")));
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        service.assignPermissions(10L, Arrays.asList("activity:view", "activity:view", null));

        verify(rolePermissionMapper, times(1)).insert(any(RolePermission.class));
    }

    @Test
    @DisplayName("授权列表传 null 视为清空该角色全部权限")
    void assignPermissionsWithNullClearsAll() {
        when(roleMapper.selectById(10L)).thenReturn(role(10L, "auditor", "审计员", 0));
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        service.assignPermissions(10L, null);

        verify(rolePermissionMapper).delete(any());
        verify(rolePermissionMapper, never()).insert(any(RolePermission.class));
        verify(permissionMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("授权时角色不存在抛出 404")
    void assignPermissionsRoleNotFound() {
        when(roleMapper.selectById(any())).thenReturn(null);

        BusinessException ex = assertBiz(() -> service.assignPermissions(10L, List.of("activity:view")));

        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
        assertEquals("角色不存在", ex.getMessage());
    }

    // ==================== 用户管理 ====================

    @Test
    @DisplayName("分页查询无结果时返回空列表，不再查角色表")
    void pageUsersReturnsEmptyPage() {
        Page<User> page = new Page<>(1L, 10L);
        page.setRecords(List.of());
        page.setTotal(0);
        doReturn(page).when(userMapper).selectPage(any(Page.class), any());

        PageVO<UserAdminVO> result = service.pageUsers(new PageQuery(), null, null);

        assertTrue(result.getRecords().isEmpty());
        assertEquals(Integer.valueOf(0), result.getTotal());
        verify(userRoleMapper, never()).selectList(any());
    }

    @Test
    @DisplayName("分页查询结果补齐角色 ID、编码与名称")
    void pageUsersFillsRoleInfo() {
        Page<User> page = new Page<>(1L, 10L);
        page.setRecords(List.of(user(1L, "alice", 1), user(2L, "bob", 0)));
        page.setTotal(2);
        doReturn(page).when(userMapper).selectPage(any(Page.class), any());
        when(userRoleMapper.selectList(any())).thenReturn(List.of(userRole(1L, 10L), userRole(2L, 20L)));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(
                role(10L, "admin", "管理员", 1), role(20L, "member", "成员", 0)));

        PageVO<UserAdminVO> result = service.pageUsers(new PageQuery(), " ali ", 1);

        assertEquals(Integer.valueOf(2), result.getTotal());
        UserAdminVO first = result.getRecords().get(0);
        assertEquals("alice", first.getUsername());
        assertEquals(List.of(Long.valueOf(10L)), first.getRoleIds());
        assertEquals(List.of("admin"), first.getRoleCodes());
        assertEquals(List.of("管理员"), first.getRoleNames());
        assertEquals(List.of("member"), result.getRecords().get(1).getRoleCodes());
    }

    @Test
    @DisplayName("用户角色指向已删除角色时跳过，不抛空指针")
    void pageUsersSkipsMissingRole() {
        Page<User> page = new Page<>(1L, 10L);
        page.setRecords(List.of(user(1L, "alice", 1)));
        page.setTotal(1);
        doReturn(page).when(userMapper).selectPage(any(Page.class), any());
        when(userRoleMapper.selectList(any())).thenReturn(List.of(userRole(1L, 99L)));
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of());

        UserAdminVO vo = service.pageUsers(new PageQuery(), null, null).getRecords().get(0);

        assertTrue(vo.getRoleIds().isEmpty());
        assertTrue(vo.getRoleCodes().isEmpty());
        assertTrue(vo.getRoleNames().isEmpty());
    }

    @Test
    @DisplayName("新建用户成功：密码落库为 BCrypt 密文，昵称空则回填用户名")
    void createUserSuccess() {
        AdminUserCreateDTO dto = userDto("  alice01 ", "  ", List.of(10L));
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));
        doAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(88L);
            return 1;
        }).when(userMapper).insert(any(User.class));

        Long id = service.createUser(dto);

        assertEquals(Long.valueOf(88L), id);
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        User saved = captor.getValue();
        assertEquals("alice01", saved.getUsername());
        assertEquals("alice01", saved.getNickname());
        assertEquals(Integer.valueOf(1), saved.getStatus());
        assertTrue(BCrypt.checkpw("abc12345", saved.getPassword()));
        verify(userRoleMapper).insert(any(UserRole.class));
    }

    @Test
    @DisplayName("新建用户密码强度不合规时抛出 400，不写入数据库")
    void createUserRejectsWeakPassword() {
        AdminUserCreateDTO dto = userDto("alice01", "alice", List.of(10L));
        when(loginCryptoService.decrypt(anyString())).thenReturn("123");

        BusinessException ex = assertBiz(() -> service.createUser(dto));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), ex.getCode());
        assertEquals("密码长度需为 8-20 位", ex.getMessage());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("新建用户用户名已被占用时抛出 1011，不写入数据库")
    void createUserRejectsDuplicateUsername() {
        AdminUserCreateDTO dto = userDto("alice01", "alice", List.of(10L));
        when(loginCryptoService.decrypt(anyString())).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(1L);

        BusinessException ex = assertBiz(() -> service.createUser(dto));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), ex.getCode());
        assertEquals("用户名已被占用", ex.getMessage());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("新建用户未选角色时抛出 400")
    void createUserRejectsEmptyRoles() {
        AdminUserCreateDTO dto = userDto("alice01", "alice", List.of());
        when(loginCryptoService.decrypt(anyString())).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);

        BusinessException ex = assertBiz(() -> service.createUser(dto));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), ex.getCode());
        assertEquals("请至少选择一个角色", ex.getMessage());
    }

    @Test
    @DisplayName("新建用户角色 ID 无效时抛出 400")
    void createUserRejectsInvalidRoleId() {
        AdminUserCreateDTO dto = userDto("alice01", "alice", List.of(10L));
        when(loginCryptoService.decrypt(anyString())).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of());

        BusinessException ex = assertBiz(() -> service.createUser(dto));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), ex.getCode());
        assertEquals("存在无效的角色", ex.getMessage());
    }

    @Test
    @DisplayName("新建用户账号状态传 2 时抛出 400")
    void createUserRejectsInvalidStatus() {
        AdminUserCreateDTO dto = userDto("alice01", "alice", List.of(10L));
        dto.setStatus(2);
        when(loginCryptoService.decrypt(anyString())).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));

        BusinessException ex = assertBiz(() -> service.createUser(dto));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), ex.getCode());
        assertEquals("账号状态只能为 0 或 1", ex.getMessage());
        verify(userMapper, never()).insert(any(User.class));
    }

    @Test
    @DisplayName("新建用户并发撞唯一索引时转换为用户名已占用")
    void createUserTranslatesDuplicateKeyOnInsert() {
        AdminUserCreateDTO dto = userDto("alice01", "alice", List.of(10L));
        when(loginCryptoService.decrypt(anyString())).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));
        when(userMapper.insert(any(User.class))).thenThrow(new DuplicateKeyException("uk_username"));

        BusinessException ex = assertBiz(() -> service.createUser(dto));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), ex.getCode());
        assertEquals("用户名已被占用", ex.getMessage());
    }

    @Test
    @DisplayName("替换用户角色成功：先删旧角色再插入，并失效该用户缓存")
    void assignUserRolesReplacesAndEvicts() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(redisService.get("rbac:roles:5")).thenReturn("member");
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));

        service.assignUserRoles(5L, List.of(20L), CURRENT_USER_ID);

        InOrder order = inOrder(userRoleMapper);
        order.verify(userRoleMapper).delete(any());
        order.verify(userRoleMapper).insert(any(UserRole.class));
        verify(redisService).delete("rbac:roles:5");
        verify(redisService).delete("rbac:perms:5");
    }

    @Test
    @DisplayName("替换角色时用户不存在抛出 404")
    void assignUserRolesUserNotFound() {
        when(userMapper.selectById(any())).thenReturn(null);

        BusinessException ex = assertBiz(() -> service.assignUserRoles(5L, List.of(20L), CURRENT_USER_ID));

        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
        assertEquals("用户不存在", ex.getMessage());
    }

    @Test
    @DisplayName("不能修改自己的角色，抛出 1012")
    void assignUserRolesRejectsSelf() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));

        BusinessException ex = assertBiz(() -> service.assignUserRoles(5L, List.of(20L), 5L));

        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), ex.getCode());
        assertEquals("不能修改自己的角色", ex.getMessage());
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    @DisplayName("移除最后一名启用中的管理员被拒，抛出 1012")
    void assignUserRolesRejectsLastAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(redisService.get("rbac:roles:5")).thenReturn("admin");
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of());

        BusinessException ex = assertBiz(() -> service.assignUserRoles(5L, List.of(20L), CURRENT_USER_ID));

        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), ex.getCode());
        assertEquals("系统至少保留一名启用中的管理员", ex.getMessage());
        verify(userRoleMapper, never()).delete(any());
    }

    @Test
    @DisplayName("还有其他启用的管理员时允许取消管理员角色")
    void assignUserRolesAllowsDemotionWhenOtherAdminExists() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(redisService.get("rbac:roles:5")).thenReturn("admin");
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of(1L));

        service.assignUserRoles(5L, List.of(20L), CURRENT_USER_ID);

        verify(roleMapper).selectOtherEnabledAdminIds(5L);
        verify(userRoleMapper).insert(any(UserRole.class));
    }

    @Test
    @DisplayName("普通用户调整角色不触发最后管理员校验")
    void assignUserRolesSkipsAdminCheckForNormalUser() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(redisService.get("rbac:roles:5")).thenReturn("member");
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));

        service.assignUserRoles(5L, List.of(20L), CURRENT_USER_ID);

        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
    }

    @Test
    @DisplayName("已禁用的管理员调整角色不触发最后管理员校验")
    void assignUserRolesSkipsAdminCheckForDisabledUser() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 0));
        when(redisService.get("rbac:roles:5")).thenReturn("admin");
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));

        service.assignUserRoles(5L, List.of(20L), CURRENT_USER_ID);

        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
        verify(userRoleMapper).insert(any(UserRole.class));
    }

    @Test
    @DisplayName("按编码追加角色成功：插入关联并失效缓存")
    void addUserRoleByCodeInsertsAndEvicts() {
        when(roleMapper.selectOne(any())).thenReturn(role(20L, "member", "成员", 0));
        when(userRoleMapper.selectCount(any())).thenReturn(0L);

        service.addUserRoleByCode(5L, "member");

        verify(userRoleMapper).insert(any(UserRole.class));
        verify(redisService).delete("rbac:roles:5");
        verify(redisService).delete("rbac:perms:5");
    }

    @Test
    @DisplayName("用户已拥有该角色时幂等返回，不重复插入也不失效缓存")
    void addUserRoleByCodeIsIdempotent() {
        when(roleMapper.selectOne(any())).thenReturn(role(20L, "member", "成员", 0));
        when(userRoleMapper.selectCount(any())).thenReturn(1L);

        service.addUserRoleByCode(5L, "member");

        verify(userRoleMapper, never()).insert(any(UserRole.class));
        verify(redisService, never()).delete(anyString());
    }

    @Test
    @DisplayName("按编码追加角色时角色不存在抛出 500")
    void addUserRoleByCodeRoleMissing() {
        when(roleMapper.selectOne(any())).thenReturn(null);

        BusinessException ex = assertBiz(() -> service.addUserRoleByCode(5L, "member"));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), ex.getCode());
        assertEquals("默认角色不存在：member", ex.getMessage());
    }

    @Test
    @DisplayName("禁用账号成功：状态落库并吊销该用户全部 token")
    void updateUserStatusDisableRevokesTokens() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(redisService.get("rbac:roles:5")).thenReturn("member");

        service.updateUserStatus(5L, 0, CURRENT_USER_ID);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(Integer.valueOf(0), captor.getValue().getStatus());
        verify(tokenService).revokeAll(5L);
    }

    @Test
    @DisplayName("启用账号不吊销 token")
    void updateUserStatusEnableKeepsTokens() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 0));

        service.updateUserStatus(5L, 1, CURRENT_USER_ID);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertEquals(Integer.valueOf(1), captor.getValue().getStatus());
        verify(tokenService, never()).revokeAll(any());
    }

    @Test
    @DisplayName("禁用最后一名管理员被拒，抛出 1012 且不改状态不吊销 token")
    void updateUserStatusRejectsLastAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(redisService.get("rbac:roles:5")).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of());

        BusinessException ex = assertBiz(() -> service.updateUserStatus(5L, 0, CURRENT_USER_ID));

        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), ex.getCode());
        assertEquals("系统至少保留一名启用中的管理员", ex.getMessage());
        verify(userMapper, never()).updateById(any(User.class));
        verify(tokenService, never()).revokeAll(any());
    }

    @Test
    @DisplayName("禁用已处于禁用状态的管理员不触发最后管理员校验，且不读角色缓存")
    void updateUserStatusSkipsCheckForAlreadyDisabledAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 0));

        service.updateUserStatus(5L, 0, CURRENT_USER_ID);

        // 短路求值：状态本就是 0 时不会去查角色码，因此不触发管理员校验
        verify(redisService, never()).get("rbac:roles:5");
        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
        verify(tokenService).revokeAll(5L);
    }

    @Test
    @DisplayName("不能修改自己的账号状态，抛出 1012")
    void updateUserStatusRejectsSelf() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));

        BusinessException ex = assertBiz(() -> service.updateUserStatus(5L, 0, 5L));

        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), ex.getCode());
        assertEquals("不能修改自己的账号状态", ex.getMessage());
        verify(userMapper, never()).updateById(any(User.class));
    }

    @Test
    @DisplayName("账号状态传 null 时抛出 400")
    void updateUserStatusRejectsNullStatus() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));

        BusinessException ex = assertBiz(() -> service.updateUserStatus(5L, null, CURRENT_USER_ID));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), ex.getCode());
        assertEquals("账号状态只能为 0 或 1", ex.getMessage());
    }

    @Test
    @DisplayName("重置密码成功：密文按 BCrypt 落库并吊销全部 token")
    void resetPasswordHashesAndRevokes() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");

        service.resetPassword(5L, "cipher");

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).updateById(captor.capture());
        assertTrue(BCrypt.checkpw("abc12345", captor.getValue().getPassword()));
        verify(tokenService).revokeAll(5L);
    }

    @Test
    @DisplayName("重置密码强度不合规时抛出 400，不更新也不吊销 token")
    void resetPasswordRejectsWeakPassword() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(loginCryptoService.decrypt(anyString())).thenReturn("abcdefgh");

        BusinessException ex = assertBiz(() -> service.resetPassword(5L, "cipher"));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), ex.getCode());
        assertEquals("密码需同时包含字母和数字", ex.getMessage());
        verify(userMapper, never()).updateById(any(User.class));
        verify(tokenService, never()).revokeAll(any());
    }

    @Test
    @DisplayName("重置不存在用户的密码抛出 404")
    void resetPasswordUserNotFound() {
        when(userMapper.selectById(any())).thenReturn(null);

        BusinessException ex = assertBiz(() -> service.resetPassword(5L, "cipher"));

        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
        assertEquals("用户不存在", ex.getMessage());
    }

    @Test
    @DisplayName("删除用户成功：清角色关联、逻辑删用户、吊销 token、失效缓存")
    void deleteUserRemovesRelationsAndRevokes() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 0));

        service.deleteUser(5L, CURRENT_USER_ID);

        InOrder order = inOrder(userRoleMapper, userMapper, tokenService);
        order.verify(userRoleMapper).delete(any());
        order.verify(userMapper).deleteById(5L);
        order.verify(tokenService).revokeAll(5L);
        verify(redisService).delete("rbac:roles:5");
        verify(redisService).delete("rbac:perms:5");
    }

    @Test
    @DisplayName("不能删除自己，抛出 1012")
    void deleteUserRejectsSelf() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));

        BusinessException ex = assertBiz(() -> service.deleteUser(5L, 5L));

        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), ex.getCode());
        assertEquals("不能删除自己", ex.getMessage());
        verify(userMapper, never()).deleteById(any());
    }

    @Test
    @DisplayName("删除最后一名启用中的管理员被拒，抛出 1012")
    void deleteUserRejectsLastAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(redisService.get("rbac:roles:5")).thenReturn("admin");
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(List.of());

        BusinessException ex = assertBiz(() -> service.deleteUser(5L, CURRENT_USER_ID));

        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), ex.getCode());
        assertEquals("系统至少保留一名启用中的管理员", ex.getMessage());
        verify(userMapper, never()).deleteById(any());
    }

    @Test
    @DisplayName("删除已禁用的管理员不触发最后管理员校验，且不读角色缓存")
    void deleteUserSkipsCheckForDisabledAdmin() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 0));

        service.deleteUser(5L, CURRENT_USER_ID);

        // 短路求值：状态本就是 0 时不会去查角色码，因此不触发管理员校验
        verify(redisService, never()).get("rbac:roles:5");
        verify(roleMapper, never()).selectOtherEnabledAdminIds(any());
        verify(userMapper).deleteById(5L);
    }

    @Test
    @DisplayName("删除不存在的用户抛出 404")
    void deleteUserNotFound() {
        when(userMapper.selectById(any())).thenReturn(null);

        BusinessException ex = assertBiz(() -> service.deleteUser(5L, CURRENT_USER_ID));

        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
        assertEquals("用户不存在", ex.getMessage());
    }

    // ==================== 空值与短路兜底 ====================

    @Test
    @DisplayName("分页查询关键词为空白且用户无角色时返回空角色列表，不查角色表")
    void pageUsersHandlesUserWithoutRoles() {
        Page<User> page = new Page<>(1L, 10L);
        page.setRecords(List.of(user(1L, "alice", 1)));
        page.setTotal(1);
        doReturn(page).when(userMapper).selectPage(any(Page.class), any());
        when(userRoleMapper.selectList(any())).thenReturn(List.of());

        UserAdminVO vo = service.pageUsers(new PageQuery(), "   ", null).getRecords().get(0);

        assertTrue(vo.getRoleIds().isEmpty());
        verify(roleMapper, never()).selectBatchIds(any());
    }

    @Test
    @DisplayName("新建用户昵称为 null 时回填用户名")
    void createUserDefaultsNicknameWhenNull() {
        AdminUserCreateDTO dto = userDto("alice01", null, List.of(10L));
        when(loginCryptoService.decrypt(anyString())).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(10L, "member", "成员", 0)));
        doAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(88L);
            return 1;
        }).when(userMapper).insert(any(User.class));

        service.createUser(dto);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userMapper).insert(captor.capture());
        assertEquals("alice01", captor.getValue().getNickname());
    }

    @Test
    @DisplayName("新建用户角色列表传 null 时抛出 400")
    void createUserRejectsNullRoleIds() {
        AdminUserCreateDTO dto = userDto("alice01", "alice", null);
        when(loginCryptoService.decrypt(anyString())).thenReturn("abc12345");
        when(userMapper.selectCount(any())).thenReturn(0L);

        BusinessException ex = assertBiz(() -> service.createUser(dto));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), ex.getCode());
        assertEquals("请至少选择一个角色", ex.getMessage());
    }

    @Test
    @DisplayName("其他管理员查询返回 null 时按没有可用管理员处理，拒绝降级")
    void assignUserRolesRejectsWhenOtherAdminQueryReturnsNull() {
        when(userMapper.selectById(5L)).thenReturn(user(5L, "bob", 1));
        when(redisService.get("rbac:roles:5")).thenReturn("admin");
        when(roleMapper.selectBatchIds(any())).thenReturn(List.of(role(20L, "member", "成员", 0)));
        when(roleMapper.selectOtherEnabledAdminIds(5L)).thenReturn(null);

        BusinessException ex = assertBiz(() -> service.assignUserRoles(5L, List.of(20L), CURRENT_USER_ID));

        assertEquals(ResultCode.PRECONDITION_FAILED.getCode(), ex.getCode());
        assertEquals("系统至少保留一名启用中的管理员", ex.getMessage());
    }

    // ==================== 测试数据构造 ====================

    private static BusinessException assertBiz(Executable action) {
        return assertThrows(BusinessException.class, action);
    }

    private static Role role(Long id, String code, String name, Integer builtin) {
        Role role = new Role();
        role.setId(id);
        role.setCode(code);
        role.setName(name);
        role.setBuiltin(builtin);
        return role;
    }

    private static Permission permission(Long id, String code) {
        Permission permission = new Permission();
        permission.setId(id);
        permission.setCode(code);
        permission.setName(code);
        permission.setGroupName("活动管理");
        permission.setSort(1);
        return permission;
    }

    private static User user(Long id, String username, Integer status) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setNickname(username);
        user.setStatus(status);
        return user;
    }

    private static UserRole userRole(Long userId, Long roleId) {
        UserRole userRole = new UserRole();
        userRole.setUserId(userId);
        userRole.setRoleId(roleId);
        return userRole;
    }

    private static RolePermission rolePermission(Long roleId, Long permissionId) {
        RolePermission rolePermission = new RolePermission();
        rolePermission.setRoleId(roleId);
        rolePermission.setPermissionId(permissionId);
        return rolePermission;
    }

    private static RoleSaveDTO roleDto(String code, String name) {
        RoleSaveDTO dto = new RoleSaveDTO();
        dto.setCode(code);
        dto.setName(name);
        return dto;
    }

    private static AdminUserCreateDTO userDto(String username, String nickname, List<Long> roleIds) {
        AdminUserCreateDTO dto = new AdminUserCreateDTO();
        dto.setUsername(username);
        dto.setPassword("cipher");
        dto.setNickname(nickname);
        dto.setRoleIds(roleIds);
        return dto;
    }
}
