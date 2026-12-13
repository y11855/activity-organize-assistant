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
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Spring Web 控制器：认证接口（登录、注册、验证码、邮箱绑定、重置密码等）。
 *
 * 该类是唯一无需登录即可访问的业务入口，除「绑定邮箱」与「获取当前登录用户」
 * 依赖 {@link UserContext} 中的登录态外，其余接口匿名开放；密码传输前由前端使用
 * 公钥加密，服务端解密后再校验，禁止明文上送。
 */
@Tag(name = "认证")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final LoginCryptoService loginCryptoService;
    private final CaptchaService captchaService;

    /** 是否信任反向代理的 X-Forwarded-For；未部署在受信代理之后时必须保持 false */
    @Value("${app.trust-proxy:false}")
    private boolean trustProxy;

    /**
     * 获取登录密码加密公钥。
     *
     * 前端使用该公钥对明文密码加密后再提交登录接口，公钥可公开且不随用户变化。
     *
     * @return 仅含 {@code publicKey} 一项的映射
     */
    @Operation(summary = "获取登录密码加密公钥")
    @GetMapping("/public-key")
    public Result<Map<String, String>> publicKey() {
        return Result.success(Map.of("publicKey", loginCryptoService.getPublicKey()));
    }

    /**
     * 生成图形验证码。
     *
     * 返回图片的 Base64 内容与验证码标识，标识需在后续请求中回传用于校验，
     * 验证码本身带有效期，过期后需重新获取。
     *
     * @return 验证码视图对象
     */
    @Operation(summary = "获取图形验证码")
    @GetMapping("/captcha")
    public Result<CaptchaService.CaptchaVO> captcha() {
        return Result.success(captchaService.generateImageCaptcha());
    }

    /**
     * 向指定邮箱发送登录验证码。
     *
     * 验证码有效期有限且同一邮箱存在发送频次限制，超限直接失败；
     * 该接口不校验邮箱是否已注册，避免暴露账号是否存在。
     *
     * @param dto 含目标邮箱
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "发送登录邮箱验证码")
    @PostMapping("/email-code")
    public Result<Void> emailCode(@Valid @RequestBody EmailCodeDTO dto, HttpServletRequest request) {
        authService.sendLoginCode(dto.getEmail(), resolveClientIp(request));
        return Result.success();
    }

    /**
     * 使用账号密码登录。
     *
     * 密码为前端用公钥加密后的密文，服务端解密后比对；校验通过返回令牌及用户信息，
     * 连续失败会触发锁定或验证码要求，具体策略由认证服务决定。
     *
     * @param dto 登录凭据
     * @return 登录结果，含令牌与用户信息
     */
    @Operation(summary = "密码登录")
    @PostMapping("/login")
    public Result<LoginVO> login(@Valid @RequestBody LoginDTO dto) {
        return Result.success(authService.login(dto));
    }

    /**
     * 使用邮箱验证码登录。
     *
     * 验证码需与发送时的邮箱一致且未过期，校验成功后验证码立即失效；
     * 返回结构与密码登录一致。
     *
     * @param dto 邮箱与验证码
     * @return 登录结果，含令牌与用户信息
     */
    @Operation(summary = "邮箱验证码登录")
    @PostMapping("/login-by-email-code")
    public Result<LoginVO> loginByEmailCode(@Valid @RequestBody EmailLoginDTO dto) {
        return Result.success(authService.loginByEmailCode(dto));
    }

    /**
     * 忘记密码场景下发送重置验证码。
     *
     * 与登录验证码用途区分，重置码只能用于重置密码接口，不能用于登录；
     * 同样受发送频次限制。
     *
     * @param dto 含目标邮箱
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "忘记密码：发送重置验证码")
    @PostMapping("/reset-code")
    public Result<Void> resetCode(@Valid @RequestBody EmailCodeDTO dto, HttpServletRequest request) {
        authService.sendResetCode(dto.getEmail(), resolveClientIp(request));
        return Result.success();
    }

    /**
     * 通过邮箱验证码重置密码。
     *
     * 需先调用发送重置验证码接口取得验证码；重置成功后旧令牌是否失效由认证服务处理，
     * 建议前端重置后引导用户重新登录。
     *
     * @param dto 邮箱、验证码与新密码
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "忘记密码：通过邮箱验证码重置密码")
    @PostMapping("/reset-password")
    public Result<Void> resetPassword(@Valid @RequestBody ResetPasswordByEmailDTO dto) {
        authService.resetPasswordByEmailCode(dto);
        return Result.success();
    }

    /**
     * 向待绑定邮箱发送验证码。
     *
     * 需要登录态，验证码绑定到当前用户与目标邮箱的组合，避免被他人用于绑定他人邮箱。
     *
     * @param dto 含待绑定邮箱
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "发送绑定邮箱验证码（需登录）")
    @PostMapping("/bind-email-code")
    public Result<Void> bindEmailCode(@Valid @RequestBody EmailCodeDTO dto) {
        authService.sendBindCode(UserContext.getCurrentUserId(), dto.getEmail());
        return Result.success();
    }

    /**
     * 为当前登录用户绑定邮箱。
     *
     * 需先获取绑定验证码；绑定成功后返回更新后的登录信息，前端应据此刷新本地用户状态。
     *
     * @param dto 邮箱与绑定验证码
     * @return 更新后的登录信息
     */
    @Operation(summary = "绑定邮箱（需登录）")
    @PostMapping("/bind-email")
    public Result<LoginVO> bindEmail(@Valid @RequestBody EmailLoginDTO dto) {
        return Result.success(authService.bindEmail(UserContext.getCurrentUserId(), dto));
    }

    /**
     * 注册新账号。
     *
     * 校验用户名与邮箱唯一性及图形验证码，注册成功后直接返回登录信息，免去二次登录。
     *
     * @param dto 注册信息
     * @return 注册后的登录信息
     */
    @Operation(summary = "注册")
    @PostMapping("/register")
    public Result<LoginVO> register(@Valid @RequestBody RegisterDTO dto) {
        return Result.success(authService.register(dto));
    }

    /**
     * 登出当前会话。
     *
     * 从请求头解析令牌并使服务端会话失效；令牌缺失时视为已登出，接口仍返回成功，
     * 保证前端登出流程幂等。
     *
     * @param authorization 请求头中的授权信息，可能为空
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "登出")
    @PostMapping("/logout")
    public Result<Void> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        authService.logout(extractToken(authorization));
        return Result.success();
    }

    /**
     * 获取当前登录用户信息。
     *
     * 依赖 {@link UserContext} 中已解析的登录态，用于前端刷新用户资料与权限标识。
     *
     * @return 当前登录信息
     */
    @Operation(summary = "获取当前登录用户")
    @GetMapping("/current")
    public Result<LoginVO> current() {
        return Result.success(authService.currentUser(UserContext.getCurrentUserId()));
    }

    /**
     * 从授权请求头中截取裸令牌。
     *
     * 仅在形如 {@code Bearer <token>} 时返回令牌部分，其他格式一律返回 {@code null}。
     *
     * @param authorization 原始请求头值
     * @return 令牌字符串，或 {@code null}
     */
    private String extractToken(String authorization) {
        if (authorization != null && authorization.startsWith("Bearer ")) {
            return authorization.substring(7);
        }
        return null;
    }

    /**
     * 客户端 IP：仅在显式信任反向代理时读取转发头，否则取连接地址，
     * 避免伪造 X-Forwarded-For 绕过验证码发送限流。
     */
    private String resolveClientIp(HttpServletRequest request) {
        if (trustProxy) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                String ip = forwarded.split(",")[0].trim();
                if (!ip.isEmpty()) {
                    return ip;
                }
            }
        }
        return request.getRemoteAddr();
    }
}
