package com.aiapp.activityassistant.common.exception;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.common.result.ResultCode;
import jakarta.validation.ConstraintViolationException;
import org.apache.shiro.authz.AuthorizationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.servlet.NoHandlerFoundException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 单元测试：全局异常处理的 HTTP 状态码、业务码与提示文案。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("业务异常沿用异常文案并映射 HTTP 状态码")
    void businessExceptionUsesItsCodeAndMessage() {
        ResponseEntity<Result<Void>> response = handler.handleBusinessException(
                new BusinessException(ResultCode.STATE_CONFLICT, "当前状态不可操作"));

        assertEquals(HttpStatus.CONFLICT, response.getStatusCode());
        assertEquals(ResultCode.STATE_CONFLICT.getCode(), response.getBody().getCode());
        assertEquals("当前状态不可操作", response.getBody().getMessage());
    }

    @Test
    @DisplayName("字段校验失败拼接字段名与提示，表单绑定失败使用异常文案")
    void validationAndBindErrorsBecomeBadRequest() {
        MethodArgumentNotValidException validException = mock(MethodArgumentNotValidException.class);
        BindingResult bindingResult = mock(BindingResult.class);
        when(validException.getBindingResult()).thenReturn(bindingResult);
        when(bindingResult.getFieldErrors()).thenReturn(List.of(
                new FieldError("dto", "username", "用户名不能为空"),
                new FieldError("dto", "password", "密码不能为空")));

        ResponseEntity<Result<Void>> valid = handler.handleValidException(validException);
        assertEquals(HttpStatus.BAD_REQUEST, valid.getStatusCode());
        assertEquals("username:用户名不能为空; password:密码不能为空", valid.getBody().getMessage());

        BindException bindException = new BindException(new Object(), "dto");
        bindException.reject("bad", "表单错误");
        ResponseEntity<Result<Void>> bind = handler.handleBindException(bindException);
        assertEquals(HttpStatus.BAD_REQUEST, bind.getStatusCode());
        assertEquals(ResultCode.PARAM_ERROR.getCode(), bind.getBody().getCode());
    }

    @Test
    @DisplayName("约束校验、缺参和请求体解析错误统一返回参数错误")
    void constraintAndBadRequestErrors() {
        ConstraintViolationException violationException = mock(ConstraintViolationException.class);
        when(violationException.getMessage()).thenReturn("参数不合法");
        ResponseEntity<Result<Void>> constraint = handler.handleConstraintViolationException(
                violationException);
        assertEquals(HttpStatus.BAD_REQUEST, constraint.getStatusCode());

        ResponseEntity<Result<Void>> badRequest = handler.handleBadRequest(
                new MissingServletRequestParameterException("id", "Long"));
        assertEquals(HttpStatus.BAD_REQUEST, badRequest.getStatusCode());

        ResponseEntity<Result<Void>> unreadable = handler.handleBadRequest(
                mock(HttpMessageNotReadableException.class));
        assertEquals(HttpStatus.BAD_REQUEST, unreadable.getStatusCode());
    }

    @Test
    @DisplayName("方法不支持返回 405，路径不存在返回 404")
    void methodNotSupportedAndNotFound() throws Exception {
        ResponseEntity<Result<Void>> method = handler.handleMethodNotSupported(
                new HttpRequestMethodNotSupportedException("POST"));
        assertEquals(HttpStatus.METHOD_NOT_ALLOWED, method.getStatusCode());

        ResponseEntity<Result<Void>> notFound = handler.handleNotFound(
                new NoHandlerFoundException("GET", "/not-exists", new HttpHeaders()));
        assertEquals(HttpStatus.NOT_FOUND, notFound.getStatusCode());
    }

    @Test
    @DisplayName("授权失败返回 403")
    void authorizationDenied() {
        ResponseEntity<Result<Void>> response = handler.handleAuthorizationDenied(
                new AuthorizationException("无权限"));

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals(ResultCode.FORBIDDEN.getCode(), response.getBody().getCode());
    }

    @Test
    @DisplayName("未知异常统一返回 500 且不暴露内部信息")
    void unknownExceptionReturnsServerError() {
        ResponseEntity<Result<Void>> response = handler.handleException(
                new RuntimeException("内部细节"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(ResultCode.SERVER_ERROR.getCode(), response.getBody().getCode());
        assertEquals(ResultCode.SERVER_ERROR.getMessage(), response.getBody().getMessage());
    }

    @Test
    @DisplayName("限流响应带上 Retry-After 头")
    void rateLimitAddsRetryAfter() {
        ResponseEntity<Result<Void>> response = handler.handleBusinessException(
                new BusinessException(ResultCode.FREQUENT_OPERATION));

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, response.getStatusCode());
        assertEquals("3", response.getHeaders().getFirst("Retry-After"));
    }
}
