package com.aiapp.activityassistant.config.shiro;

import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.service.RbacService;
import com.aiapp.activityassistant.service.TokenService;
import com.aiapp.activityassistant.service.UserService;
import org.apache.shiro.authc.IncorrectCredentialsException;
import org.apache.shiro.authc.LockedAccountException;
import org.apache.shiro.authc.SimpleAuthenticationInfo;
import org.apache.shiro.authc.UnknownAccountException;
import org.apache.shiro.authc.UsernamePasswordToken;
import org.apache.shiro.authz.AuthorizationInfo;
import org.apache.shiro.subject.SimplePrincipalCollection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：Shiro Realm 的 Bearer token 认证与角色权限读取。
 */
@ExtendWith(MockitoExtension.class)
class UserRealmTest {

    @Mock
    private TokenService tokenService;

    @Mock
    private UserService userService;

    @Mock
    private RbacService rbacService;

    private UserRealm realm;

    @BeforeEach
    void setUp() {
        realm = new UserRealm(tokenService, userService, rbacService);
    }

    @Test
    void supportsOnlyBearerToken() {
        assertTrue(realm.supports(new BearerAuthenticationToken("token")));
        assertFalse(realm.supports(new UsernamePasswordToken("zhangsan", "123456")));
    }

    @Test
    void validTokenLoadsUserRolesAndPermissions() {
        when(tokenService.resolveUserId("valid-token")).thenReturn(2L);
        User user = new User();
        user.setId(2L);
        user.setUsername("zhangsan");
        user.setStatus(1);
        when(userService.getById(2L)).thenReturn(user);
        when(rbacService.listRoleCodes(2L)).thenReturn(List.of("member"));
        when(rbacService.listPermissionCodes(2L)).thenReturn(List.of("activity:view", "task:view"));

        SimpleAuthenticationInfo info = (SimpleAuthenticationInfo) realm.doGetAuthenticationInfo(
                new BearerAuthenticationToken("valid-token"));

        assertNotNull(info);
        LoginUser loginUser = (LoginUser) info.getPrincipals().getPrimaryPrincipal();
        assertEquals(2L, loginUser.getId());
        assertEquals("zhangsan", loginUser.getUsername());
        assertEquals(List.of("member"), loginUser.getRoles());
        assertEquals(Set.of("activity:view", "task:view"), loginUser.getPermissions());
    }

    @Test
    void expiredTokenIsRejected() {
        when(tokenService.resolveUserId("expired-token")).thenReturn(null);

        assertThrows(IncorrectCredentialsException.class, () ->
                realm.doGetAuthenticationInfo(new BearerAuthenticationToken("expired-token")));

        verifyNoInteractions(userService, rbacService);
    }

    @Test
    void missingUserIsRejected() {
        when(tokenService.resolveUserId("orphan-token")).thenReturn(99L);
        when(userService.getById(99L)).thenReturn(null);

        assertThrows(UnknownAccountException.class, () ->
                realm.doGetAuthenticationInfo(new BearerAuthenticationToken("orphan-token")));

        verifyNoInteractions(rbacService);
    }

    @Test
    void disabledUserIsRejectedEvenWithValidToken() {
        when(tokenService.resolveUserId("disabled-token")).thenReturn(5L);
        User user = new User();
        user.setId(5L);
        user.setUsername("zhaoliu");
        user.setStatus(0);
        when(userService.getById(5L)).thenReturn(user);

        assertThrows(LockedAccountException.class, () ->
                realm.doGetAuthenticationInfo(new BearerAuthenticationToken("disabled-token")));

        verifyNoInteractions(rbacService);
    }

    @Test
    void authorizationInfoComesFromPrincipalWithoutAnotherQuery() {
        LoginUser loginUser = new LoginUser(
                2L, "zhangsan", List.of("member"), Set.of("activity:view", "task:view"));
        SimplePrincipalCollection principals = new SimplePrincipalCollection(loginUser, realm.getName());

        AuthorizationInfo info = realm.doGetAuthorizationInfo(principals);

        assertTrue(info.getRoles().contains("member"));
        assertTrue(info.getStringPermissions().contains("activity:view"));
        assertTrue(info.getStringPermissions().contains("task:view"));
        verifyNoInteractions(tokenService, userService, rbacService);
    }
}
