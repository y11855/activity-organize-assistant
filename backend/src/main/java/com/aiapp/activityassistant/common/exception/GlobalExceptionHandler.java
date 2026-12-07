package com.aiapp.activityassistant.common.exception;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.common.result.ResultCode;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.apache.shiro.authz.AuthorizationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局异常处理：响应体沿用 {@link Result}，同时让 HTTP 状态码与业务码保持一致，
 * 便于网关、日志、监控与浏览器按标准状态码判断成败。
 *
 * <p>处理顺序按异常具体程度匹配，兜底的 {@link #handleException(Exception)} 只暴露
 * 「服务器内部错误」，真实堆栈仅进日志，避免泄露实现细节。</p>
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 业务异常：沿用异常自带的 code 与文案，状态码由 {@link ResultCode} 反查。
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<Void>> handleBusinessException(BusinessException e) {
        log.warn("业务异常: {}", e.getMessage());
        return fail(e.getCode(), e.getMessage());
    }

    /**
     * 请求体 {@code @Valid} 校验失败：把各字段的「字段名:提示」拼成一条文案返回。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<Void>> handleValidException(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ":" + f.getDefaultMessage())
                .collect(Collectors.joining("; "));
        return fail(ResultCode.PARAM_ERROR.getCode(), message);
    }

    /** 表单/查询参数绑定失败 */
    @ExceptionHandler(BindException.class)
    public ResponseEntity<Result<Void>> handleBindException(BindException e) {
        return fail(ResultCode.PARAM_ERROR.getCode(), e.getMessage());
    }

    /** 方法参数上的约束校验失败（如 {@code @RequestParam} 加校验注解） */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<Void>> handleConstraintViolationException(ConstraintViolationException e) {
        return fail(ResultCode.PARAM_ERROR.getCode(), e.getMessage());
    }

    /**
     * 路径变量/请求参数类型不匹配、缺参、请求体无法解析，均属于客户端参数问题
     */
    @ExceptionHandler({MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class,
            HttpMessageNotReadableException.class})
    public ResponseEntity<Result<Void>> handleBadRequest(Exception e) {
        log.warn("请求参数错误: {}", e.getMessage());
        return fail(ResultCode.PARAM_ERROR);
    }

    /** 请求方法与接口不匹配（如 GET 调 POST 接口） */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Result<Void>> handleMethodNotSupported(HttpRequestMethodNotSupportedException e) {
        log.warn("请求方法不支持: {}", e.getMessage());
        return fail(ResultCode.METHOD_NOT_ALLOWED);
    }

    /** 路径与静态资源均未命中 */
    @ExceptionHandler({NoHandlerFoundException.class, NoResourceFoundException.class})
    public ResponseEntity<Result<Void>> handleNotFound(Exception e) {
        return fail(ResultCode.NOT_FOUND);
    }

    /**
     * 方法级权限校验失败（@RequiresPermissions 拒绝）
     */
    @ExceptionHandler(AuthorizationException.class)
    public ResponseEntity<Result<Void>> handleAuthorizationDenied(AuthorizationException e) {
        log.warn("权限不足: {}", e.getMessage());
        return fail(ResultCode.FORBIDDEN);
    }

    /**
     * 兜底异常：记录完整堆栈，对外只返回通用错误，避免把内部实现细节暴露给前端。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<Void>> handleException(Exception e) {
        log.error("系统异常", e);
        return fail(ResultCode.SERVER_ERROR);
    }

    /** 按枚举组装失败响应 */
    private ResponseEntity<Result<Void>> fail(ResultCode resultCode) {
        return fail(resultCode.getCode(), resultCode.getMessage());
    }

    /**
     * 统一出口：业务码反查 HTTP 状态码；限流场景补充 Retry-After 头。
     */
    private ResponseEntity<Result<Void>> fail(Integer code, String message) {
        HttpStatus status = ResultCode.toHttpStatus(code);
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(status);
        // 限流响应带上 Retry-After，前端可据此提示「X 秒后再试」
        if (status == HttpStatus.TOO_MANY_REQUESTS) {
            builder.header("Retry-After", "3");
        }
        return builder.body(Result.fail(code, message));
    }
}
