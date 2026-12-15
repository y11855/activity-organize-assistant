package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.EmailCodeDTO;
import com.aiapp.activityassistant.dto.EmailLoginDTO;
import com.aiapp.activityassistant.dto.LoginDTO;
import com.aiapp.activityassistant.dto.RegisterDTO;
import com.aiapp.activityassistant.dto.ResetPasswordByEmailDTO;
import com.aiapp.activityassistant.service.AuthService;
import com.aiapp.activityassistant.service.CaptchaService;
import com.aiapp.activityassistant.service.LoginCryptoService;
import com.aiapp.activityassistant.vo.LoginVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：认证控制器的请求委托与客户端 IP 解析。
 */
@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    @Mock
    private AuthService authService;
    @Mock
    private LoginCryptoService loginCryptoService;
    @Mock
    private CaptchaService captchaService;

    private AuthController controller;

    @BeforeEach
    void setUp() {
        controller = new AuthController(authService, loginCryptoService, captchaService);
        UserContext.setCurrentUser(1L, List.of("member"), List.of("activity:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("公开接口分别委托认证、公钥与验证码服务")
    void publicEndpointsDelegate() {
        when(loginCryptoService.getPublicKey()).thenReturn("public-key");
        CaptchaService.CaptchaVO captcha = org.mockito.Mockito.mock(CaptchaService.CaptchaVO.class);
        when(captchaService.generateImageCaptcha()).thenReturn(captcha);

        Result<java.util.Map<String, String>> key = controller.publicKey();
        Result<CaptchaService.CaptchaVO> captchaResult = controller.captcha();

        assertEquals("public-key", key.getData().get("publicKey"));
        assertEquals(captcha, captchaResult.getData());
    }

    @Test
    @DisplayName("登录、邮箱登录、注册与重置密码委托 AuthService")
    void authEndpointsDelegate() {
        LoginDTO login = new LoginDTO();
        EmailLoginDTO emailLogin = new EmailLoginDTO();
        RegisterDTO register = new RegisterDTO();
        ResetPasswordByEmailDTO reset = new ResetPasswordByEmailDTO();
        LoginVO loginVO = new LoginVO();
        when(authService.login(login)).thenReturn(loginVO);
        when(authService.loginByEmailCode(emailLogin)).thenReturn(loginVO);
        when(authService.register(register)).thenReturn(loginVO);

        assertEquals(loginVO, controller.login(login).getData());
        assertEquals(loginVO, controller.loginByEmailCode(emailLogin).getData());
        assertEquals(loginVO, controller.register(register).getData());
        controller.resetPassword(reset);
        verify(authService).resetPasswordByEmailCode(reset);
    }

    @Test
    @DisplayName("邮箱验证码、绑定邮箱与当前用户读取正确")
    void emailAndCurrentUserEndpoints() {
        EmailCodeDTO code = new EmailCodeDTO();
        code.setEmail("a@b.com");
        EmailLoginDTO emailLogin = new EmailLoginDTO();
        LoginVO loginVO = new LoginVO();
        when(authService.bindEmail(eq(1L), any())).thenReturn(loginVO);
        when(authService.currentUser(1L)).thenReturn(loginVO);

        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.1");
        controller.emailCode(code, request);
        controller.resetCode(code, request);
        controller.bindEmailCode(code);
        assertEquals(loginVO, controller.bindEmail(emailLogin).getData());
        assertEquals(loginVO, controller.current().getData());

        verify(authService).sendLoginCode("a@b.com", "10.0.0.1");
        verify(authService).sendResetCode("a@b.com", "10.0.0.1");
        verify(authService).sendBindCode(1L, "a@b.com");
    }

    @Test
    @DisplayName("信任代理时使用 X-Forwarded-For，否则使用连接地址")
    void resolvesClientIp() {
        ReflectionTestUtils.setField(controller, "trustProxy", true);
        EmailCodeDTO code = new EmailCodeDTO();
        code.setEmail("a@b.com");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("X-Forwarded-For", "1.2.3.4, 5.6.7.8");
        request.setRemoteAddr("10.0.0.1");

        controller.emailCode(code, request);

        verify(authService).sendLoginCode("a@b.com", "1.2.3.4");
    }

    @Test
    @DisplayName("登出兼容 Bearer 头，缺失或非法头传 null")
    void logoutExtractsBearerToken() {
        controller.logout("Bearer token-1");
        controller.logout("Basic xxx");
        controller.logout(null);

        verify(authService).logout("token-1");
        verify(authService, org.mockito.Mockito.times(2)).logout(null);
        assertTrue(Result.success().getCode() == 200);
    }
}
