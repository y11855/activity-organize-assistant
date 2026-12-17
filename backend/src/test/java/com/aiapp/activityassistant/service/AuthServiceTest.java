package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.EmailLoginDTO;
import com.aiapp.activityassistant.dto.LoginDTO;
import com.aiapp.activityassistant.dto.RegisterDTO;
import com.aiapp.activityassistant.dto.ResetPasswordByEmailDTO;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.vo.LoginVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：登录、注册、验证码发送与重置密码等认证分支。
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    /** init.sql 中 admin/123456 使用的 BCrypt 哈希 */
    private static final String PASSWORD_HASH =
            "$2a$10$2GpwFmBnAa9WCxIvp0otQesHl39jYCAMG9YlYiuAezvH7R./dsw8a";

    @Mock
    private UserService userService;
    @Mock
    private LoginCryptoService loginCryptoService;
    @Mock
    private TokenService tokenService;
    @Mock
    private RbacService rbacService;
    @Mock
    private CaptchaService captchaService;
    @Mock
    private EmailCodeService emailCodeService;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(userService, loginCryptoService, tokenService,
                rbacService, captchaService, emailCodeService);
    }

    @Test
    @DisplayName("密码登录成功后签发 token 并组装角色权限")
    void loginSuccessReturnsTokenAndPermissions() {
        LoginDTO dto = new LoginDTO();
        dto.setUsername("admin");
        dto.setPassword("cipher");
        dto.setCaptchaKey("k1");
        dto.setCaptchaCode("abcd");

        User user = user(1L, "admin", PASSWORD_HASH, 1);
        when(loginCryptoService.decrypt("cipher")).thenReturn("123456");
        when(userService.getByUsername("admin")).thenReturn(user);
        when(tokenService.issue(1L)).thenReturn("token-1");
        when(rbacService.listRoleCodes(1L)).thenReturn(List.of("admin"));
        when(rbacService.listRoleNames(1L)).thenReturn(List.of("系统管理员"));
        when(rbacService.listPermissionCodes(1L)).thenReturn(List.of("activity:view", "log:view"));

        LoginVO vo = authService.login(dto);

        verify(captchaService).verifyImageCaptcha("k1", "abcd");
        assertEquals("token-1", vo.getToken());
        assertEquals(1L, vo.getId());
        assertEquals("admin", vo.getUsername());
        assertEquals(List.of("admin"), vo.getRoles());
        assertEquals(List.of("系统管理员"), vo.getRoleNames());
        assertEquals(List.of("activity:view", "log:view"), vo.getPermissions());
    }

    @Test
    @DisplayName("密码错误统一返回用户名或密码错误")
    void loginWrongPasswordIsRejected() {
        LoginDTO dto = loginDto("admin", "wrong-cipher");
        when(loginCryptoService.decrypt("wrong-cipher")).thenReturn("wrong-password");
        when(userService.getByUsername("admin")).thenReturn(user(1L, "admin", PASSWORD_HASH, 1));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.login(dto));

        assertEquals(ResultCode.LOGIN_FAILED.getCode(), exception.getCode());
        verify(tokenService, never()).issue(anyLong());
    }

    @Test
    @DisplayName("禁用账号即使密码正确也拒绝登录")
    void loginDisabledAccountIsRejected() {
        LoginDTO dto = loginDto("admin", "cipher");
        when(loginCryptoService.decrypt("cipher")).thenReturn("123456");
        when(userService.getByUsername("admin")).thenReturn(user(1L, "admin", PASSWORD_HASH, 0));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.login(dto));

        assertEquals(ResultCode.FORBIDDEN.getCode(), exception.getCode());
        verifyNoInteractions(tokenService);
    }

    @Test
    @DisplayName("注册成功后写入用户、授予默认角色并签发 token")
    void registerSuccessCreatesUserAndIssuesToken() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername(" newuser ");
        dto.setPassword("cipher");
        dto.setNickname(" 新用户 ");
        dto.setEmail(null);

        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userService.getByUsername("newuser")).thenReturn(null);
        when(userService.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(9L);
            return true;
        });
        when(tokenService.issue(9L)).thenReturn("new-token");
        when(rbacService.listRoleCodes(9L)).thenReturn(List.of("member"));
        when(rbacService.listRoleNames(9L)).thenReturn(List.of("普通成员"));
        when(rbacService.listPermissionCodes(9L)).thenReturn(List.of("activity:view"));

        LoginVO vo = authService.register(dto);

        verify(rbacService).addUserRoleByCode(9L, "member");
        assertEquals("new-token", vo.getToken());
        assertEquals("newuser", vo.getUsername());
        assertEquals("新用户", vo.getNickname());
        assertEquals(List.of("member"), vo.getRoles());
    }

    @Test
    @DisplayName("注册时用户名已存在会返回重复错误")
    void registerDuplicateUsernameIsRejected() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername("admin");
        dto.setPassword("cipher");
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userService.getByUsername("admin")).thenReturn(user(1L, "admin", PASSWORD_HASH, 1));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.register(dto));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), exception.getCode());
        verify(userService, never()).save(any(User.class));
    }

    @Test
    @DisplayName("邮箱未绑定账号时发送登录验证码静默成功")
    void sendLoginCodeSkipsUnknownEmail() {
        when(userService.getByEmail("none@example.com")).thenReturn(null);

        authService.sendLoginCode("none@example.com", "127.0.0.1");

        verify(emailCodeService).checkIpLimit("login", "127.0.0.1");
        verify(emailCodeService, never()).send(any());
    }

    @Test
    @DisplayName("重置密码会校验验证码、更新密码并吊销全部 token")
    void resetPasswordUpdatesHashAndRevokesTokens() {
        ResetPasswordByEmailDTO dto = new ResetPasswordByEmailDTO();
        dto.setEmail("admin@example.com");
        dto.setCode("123456");
        dto.setPassword("cipher");

        User user = user(1L, "admin", PASSWORD_HASH, 1);
        when(userService.getByEmail("admin@example.com")).thenReturn(user);
        when(loginCryptoService.decrypt("cipher")).thenReturn("newPass123");

        authService.resetPasswordByEmailCode(dto);

        verify(emailCodeService).verifyReset("admin@example.com", "123456");
        verify(userService).updateById(user);
        verify(tokenService).revokeAll(1L);
        assertTrue(user.getPassword().startsWith("$2"));
        assertNotNull(user.getPassword());
    }

    @Test
    @DisplayName("当前用户不存在时抛未授权异常")
    void currentUserMissingIsUnauthorized() {
        when(userService.getById(99L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.currentUser(99L));

        assertEquals(ResultCode.UNAUTHORIZED.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("登出委托 TokenService 吊销 token")
    void logoutRevokesToken() {
        authService.logout("token");

        verify(tokenService).revoke("token");
    }

    @Test
    @DisplayName("邮箱验证码登录校验验证码后签发 token")
    void loginByEmailCodeSuccess() {
        EmailLoginDTO dto = new EmailLoginDTO();
        dto.setEmail("admin@example.com");
        dto.setCode("123456");
        User user = user(1L, "admin", PASSWORD_HASH, 1);
        user.setEmail("admin@example.com");
        when(userService.getByEmail("admin@example.com")).thenReturn(user);
        when(tokenService.issue(1L)).thenReturn("token-email");
        when(rbacService.listRoleCodes(1L)).thenReturn(List.of("member"));
        when(rbacService.listRoleNames(1L)).thenReturn(List.of("普通成员"));
        when(rbacService.listPermissionCodes(1L)).thenReturn(List.of("activity:view"));

        LoginVO vo = authService.loginByEmailCode(dto);

        verify(emailCodeService).verify("admin@example.com", "123456");
        assertEquals("token-email", vo.getToken());
    }

    @Test
    @DisplayName("邮箱未绑定或账号禁用时拒绝邮箱登录")
    void loginByEmailCodeRejectsUnavailableAccount() {
        EmailLoginDTO unbound = new EmailLoginDTO();
        unbound.setEmail("none@example.com");
        when(userService.getByEmail("none@example.com")).thenReturn(null);
        assertEquals(ResultCode.EMAIL_NOT_BOUND.getCode(),
                assertThrows(BusinessException.class, () -> authService.loginByEmailCode(unbound)).getCode());

        EmailLoginDTO disabled = new EmailLoginDTO();
        disabled.setEmail("disabled@example.com");
        when(userService.getByEmail("disabled@example.com"))
                .thenReturn(user(2L, "disabled", PASSWORD_HASH, 0));
        assertEquals(ResultCode.FORBIDDEN.getCode(),
                assertThrows(BusinessException.class, () -> authService.loginByEmailCode(disabled)).getCode());
        verifyNoInteractions(emailCodeService);
    }

    @Test
    @DisplayName("绑定邮箱验证码拒绝占用他人邮箱")
    void sendBindCodeRejectsOccupiedEmail() {
        User other = user(2L, "other", PASSWORD_HASH, 1);
        when(userService.getByEmail("other@example.com")).thenReturn(other);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.sendBindCode(1L, "other@example.com"));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), exception.getCode());
        verify(emailCodeService, never()).send(any());
    }

    @Test
    @DisplayName("发送绑定邮箱验证码成功并校验当前账号")
    void sendBindCodeSendsMail() {
        User current = user(1L, "admin", PASSWORD_HASH, 1);
        when(userService.getByEmail("new@example.com")).thenReturn(null);
        when(userService.getById(1L)).thenReturn(current);

        authService.sendBindCode(1L, "new@example.com");

        verify(emailCodeService).send("new@example.com");
    }

    @Test
    @DisplayName("绑定邮箱成功后写入账号并返回登录信息")
    void bindEmailUpdatesUser() {
        User current = user(1L, "admin", PASSWORD_HASH, 1);
        when(userService.getById(1L)).thenReturn(current);
        when(rbacService.listRoleCodes(1L)).thenReturn(List.of("member"));
        when(rbacService.listRoleNames(1L)).thenReturn(List.of("普通成员"));
        when(rbacService.listPermissionCodes(1L)).thenReturn(List.of("activity:view"));
        EmailLoginDTO dto = new EmailLoginDTO();
        dto.setEmail("new@example.com");
        dto.setCode("123456");

        LoginVO vo = authService.bindEmail(1L, dto);

        verify(emailCodeService).verify("new@example.com", "123456");
        verify(userService).updateById(current);
        assertEquals("new@example.com", current.getEmail());
        assertEquals("new@example.com", vo.getEmail());
    }

    @Test
    @DisplayName("忘记密码验证码发送委托邮件服务")
    void sendResetCodeSendsMail() {
        User user = user(1L, "admin", PASSWORD_HASH, 1);
        when(userService.getByEmail("admin@example.com")).thenReturn(user);

        authService.sendResetCode("admin@example.com", "1.2.3.4");

        verify(emailCodeService).checkIpLimit("reset", "1.2.3.4");
        verify(emailCodeService).sendReset("admin@example.com");
    }

    @Test
    @DisplayName("解析 token 委托 TokenService")
    void resolveUserIdDelegates() {
        when(tokenService.resolveUserId("t")).thenReturn(2L);
        assertEquals(2L, authService.resolveUserId("t"));
    }

    @Test
    @DisplayName("禁用账号请求登录验证码时静默跳过发信")
    void sendLoginCodeSkipsDisabledAccount() {
        when(userService.getByEmail("disabled@example.com"))
                .thenReturn(user(1L, "disabled", PASSWORD_HASH, 0));

        authService.sendLoginCode("disabled@example.com", "1.2.3.4");

        verify(emailCodeService).checkIpLimit("login", "1.2.3.4");
        verify(emailCodeService, never()).send(any());
    }

    @Test
    @DisplayName("绑定邮箱验证码拒绝重复绑定当前账号邮箱")
    void sendBindCodeRejectsAlreadyBoundCurrentEmail() {
        User current = user(1L, "admin", PASSWORD_HASH, 1);
        current.setEmail("admin@example.com");
        when(userService.getByEmail("admin@example.com")).thenReturn(current);
        when(userService.getById(1L)).thenReturn(current);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.sendBindCode(1L, "admin@example.com"));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), exception.getCode());
        verify(emailCodeService, never()).send(any());
    }

    @Test
    @DisplayName("绑定邮箱拒绝其他账号占用的邮箱")
    void bindEmailRejectsOtherAccountEmail() {
        User other = user(2L, "other", PASSWORD_HASH, 1);
        when(userService.getByEmail("other@example.com")).thenReturn(other);
        EmailLoginDTO dto = new EmailLoginDTO();
        dto.setEmail("other@example.com");
        dto.setCode("123456");

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.bindEmail(1L, dto));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), exception.getCode());
        verify(emailCodeService, never()).verify(any(), any());
    }

    @Test
    @DisplayName("邮箱已绑定时登录验证码正常发信")
    void sendLoginCodeSendsForActiveAccount() {
        when(userService.getByEmail("admin@example.com"))
                .thenReturn(user(1L, "admin", PASSWORD_HASH, 1));

        authService.sendLoginCode("admin@example.com", "127.0.0.1");

        verify(emailCodeService).checkIpLimit("login", "127.0.0.1");
        verify(emailCodeService).send("admin@example.com");
    }

    @Test
    @DisplayName("绑定验证码在当前用户不存在时返回未授权")
    void sendBindCodeRejectsMissingCurrentUser() {
        when(userService.getByEmail("new@example.com")).thenReturn(null);
        when(userService.getById(1L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.sendBindCode(1L, "new@example.com"));

        assertEquals(ResultCode.UNAUTHORIZED.getCode(), exception.getCode());
        verify(emailCodeService, never()).send(any());
    }

    @Test
    @DisplayName("绑定邮箱时当前用户不存在返回未授权")
    void bindEmailRejectsMissingCurrentUser() {
        EmailLoginDTO dto = new EmailLoginDTO();
        dto.setEmail("new@example.com");
        dto.setCode("123456");
        when(userService.getByEmail("new@example.com")).thenReturn(null);
        when(userService.getById(1L)).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.bindEmail(1L, dto));

        assertEquals(ResultCode.UNAUTHORIZED.getCode(), exception.getCode());
        verify(emailCodeService).verify("new@example.com", "123456");
    }

    @Test
    @DisplayName("重置密码验证码对未绑定或禁用账号静默跳过")
    void sendResetCodeSkipsUnavailableAccounts() {
        when(userService.getByEmail("none@example.com")).thenReturn(null);
        when(userService.getByEmail("disabled@example.com"))
                .thenReturn(user(2L, "disabled", PASSWORD_HASH, 0));

        authService.sendResetCode("none@example.com", "1.2.3.4");
        authService.sendResetCode("disabled@example.com", "1.2.3.4");

        verify(emailCodeService, never()).sendReset(any());
    }

    @Test
    @DisplayName("重置密码时邮箱未绑定返回 EMAIL_NOT_BOUND")
    void resetPasswordRejectsUnboundEmail() {
        ResetPasswordByEmailDTO dto = new ResetPasswordByEmailDTO();
        dto.setEmail("none@example.com");
        dto.setCode("123456");
        dto.setPassword("cipher");
        when(userService.getByEmail("none@example.com")).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.resetPasswordByEmailCode(dto));

        assertEquals(ResultCode.EMAIL_NOT_BOUND.getCode(), exception.getCode());
        verify(emailCodeService, never()).verifyReset(any(), any());
    }

    @Test
    @DisplayName("注册时邮箱已被占用会返回重复错误")
    void registerDuplicateEmailIsRejected() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername("newuser");
        dto.setPassword("cipher");
        dto.setEmail("used@example.com");
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userService.getByUsername("newuser")).thenReturn(null);
        when(userService.getByEmail("used@example.com")).thenReturn(user(2L, "other", PASSWORD_HASH, 1));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.register(dto));

        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), exception.getCode());
        verify(userService, never()).save(any(User.class));
    }

    @Test
    @DisplayName("注册未填昵称时使用用户名，保存冲突时返回重复错误")
    void registerDefaultsNicknameAndHandlesUniqueKeyConflict() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername("auto");
        dto.setPassword("cipher");
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userService.getByUsername("auto")).thenReturn(null);
        when(userService.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(9L);
            return true;
        });
        when(tokenService.issue(9L)).thenReturn("new-token");

        LoginVO created = authService.register(dto);
        assertEquals("auto", created.getNickname());

        when(userService.getByUsername("auto2")).thenReturn(null);
        dto.setUsername("auto2");
        when(userService.save(any(User.class))).thenThrow(new DuplicateKeyException("dup"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.register(dto));
        assertEquals(ResultCode.RESOURCE_DUPLICATE.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("查询当前用户成功时返回角色与权限信息")
    void currentUserReturnsProfile() {
        User user = user(1L, "admin", PASSWORD_HASH, 1);
        when(userService.getById(1L)).thenReturn(user);
        when(rbacService.listRoleCodes(1L)).thenReturn(List.of("admin"));
        when(rbacService.listRoleNames(1L)).thenReturn(List.of("系统管理员"));
        when(rbacService.listPermissionCodes(1L)).thenReturn(List.of("activity:view"));

        LoginVO vo = authService.currentUser(1L);

        assertEquals("admin", vo.getUsername());
        assertEquals(List.of("admin"), vo.getRoles());
        assertEquals("activity:view", vo.getPermissions().get(0));
    }

    @Test
    @DisplayName("用户名不存在时登录返回统一的用户名或密码错误")
    void loginUnknownUserIsRejected() {
        LoginDTO dto = loginDto("ghost", "cipher");
        when(loginCryptoService.decrypt("cipher")).thenReturn("123456");
        when(userService.getByUsername("ghost")).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> authService.login(dto));

        assertEquals(ResultCode.LOGIN_FAILED.getCode(), exception.getCode());
        verify(tokenService, never()).issue(anyLong());
    }

    @Test
    @DisplayName("注册时空白邮箱按未填写处理，空白昵称回退用户名")
    void registerTreatsBlankEmailAndNicknameAsEmpty() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername("blank-profile");
        dto.setPassword("cipher");
        dto.setEmail("   ");
        dto.setNickname("   ");
        when(loginCryptoService.decrypt("cipher")).thenReturn("abc12345");
        when(userService.getByUsername("blank-profile")).thenReturn(null);
        when(userService.save(any(User.class))).thenAnswer(invocation -> {
            User saved = invocation.getArgument(0);
            saved.setId(9L);
            return true;
        });

        LoginVO vo = authService.register(dto);

        assertEquals("blank-profile", vo.getNickname());
        verify(userService, never()).getByEmail(any());
    }

    private LoginDTO loginDto(String username, String password) {
        LoginDTO dto = new LoginDTO();
        dto.setUsername(username);
        dto.setPassword(password);
        dto.setCaptchaKey("k");
        dto.setCaptchaCode("code");
        return dto;
    }

    private User user(Long id, String username, String passwordHash, int status) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setPassword(passwordHash);
        user.setNickname(username);
        user.setStatus(status);
        return user;
    }
}
