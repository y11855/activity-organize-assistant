package com.aiapp.activityassistant.common.log;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.config.CachedBodyFilter;
import com.aiapp.activityassistant.entity.SysLog;
import com.aiapp.activityassistant.service.LogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 单元测试：日志采集拦截器的路径过滤、日志类型与用户信息补充。
 */
@ExtendWith(MockitoExtension.class)
class LogInterceptorTest {

    @Mock
    private LogService logService;

    private LogInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new LogInterceptor(logService, new ObjectMapper());
        UserContext.clear();
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("普通 GET 接口记录为 api 日志并关联当前用户")
    void recordsApiLog() {
        UserContext.setCurrentUser(1L, List.of("member"), List.of("activity:view"));
        UserContext.setCurrentUserName("admin");
        MockHttpServletRequest request = request("GET", "/api/activities/mine");
        request.setQueryString("keyword=night");
        request.addHeader("User-Agent", "JUnit");
        MockHttpServletResponse response = response(200);

        interceptor.preHandle(request, response, new Object());
        interceptor.afterCompletion(request, response, new Object(), null);

        SysLog log = captureLog();
        assertEquals("api", log.getLogType());
        assertEquals("我的活动", log.getModule());
        assertEquals("/activities/mine", log.getRequestUri());
        assertEquals("GET", log.getMethod());
        assertEquals(200, log.getStatusCode());
        assertEquals(1, log.getSuccess());
        assertEquals(1L, log.getUserId());
        assertEquals("admin", log.getUserName());
        assertEquals("10.0.0.1", log.getIp());
        assertEquals("JUnit", log.getClient());
        assertNotNull(log.getDuration());
        assertEquals("keyword=night", log.getRequestParams());
    }

    @Test
    @DisplayName("POST 写接口记录为操作日志")
    void recordsOperationLog() {
        MockHttpServletRequest request = request("POST", "/api/activities");
        MockHttpServletResponse response = response(200);

        interceptor.preHandle(request, response, new Object());
        interceptor.afterCompletion(request, response, new Object(), null);

        SysLog log = captureLog();
        assertEquals("operation", log.getLogType());
        assertEquals("活动", log.getModule());
        assertEquals("/activities", log.getRequestUri());
    }

    @Test
    @DisplayName("静态资源与聊天接口不采集")
    void ignoresStaticAndChatRequests() {
        MockHttpServletRequest uploadRequest = request("GET", "/api/uploads/a.png");
        MockHttpServletResponse response = response(200);
        interceptor.afterCompletion(uploadRequest, response, new Object(), null);

        MockHttpServletRequest chatRequest = request("POST", "/api/activities/1/chat/2");
        interceptor.afterCompletion(chatRequest, response, new Object(), null);

        verifyNoInteractions(logService);
    }

    @Test
    @DisplayName("失败请求记录为 exception 并提取响应体错误文案")
    void recordsExceptionLog() {
        MockHttpServletRequest request = request("GET", "/api/tasks");
        request.setAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE,
                "{\"code\":500,\"message\":\"服务器异常\"}");
        MockHttpServletResponse response = response(500);

        interceptor.preHandle(request, response, new Object());
        interceptor.afterCompletion(request, response, new Object(), null);

        SysLog log = captureLog();
        assertEquals("exception", log.getLogType());
        assertEquals(0, log.getSuccess());
        assertEquals("服务器异常", log.getErrorMsg());
    }

    @Test
    @DisplayName("登录请求从请求体补充用户名、从响应体补充用户 ID")
    void loginLogFillsUserFromBody() {
        MockHttpServletRequest request = request("POST", "/api/auth/login");
        request.setAttribute(CachedBodyFilter.BODY_CONTENT_ATTRIBUTE,
                "{\"username\":\"admin\"}");
        request.setAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE,
                "{\"code\":200,\"data\":{\"id\":\"1\"}}");
        MockHttpServletResponse response = response(200);

        interceptor.preHandle(request, response, new Object());
        interceptor.afterCompletion(request, response, new Object(), null);

        SysLog log = captureLog();
        assertEquals("login", log.getLogType());
        assertEquals("用户登录", log.getOperation());
        assertEquals("admin", log.getUserName());
        assertEquals(1L, log.getUserId());
    }

    @Test
    @DisplayName("未信任代理时忽略伪造的 X-Forwarded-For")
    void ignoresForwardedHeaderByDefault() {
        MockHttpServletRequest request = request("GET", "/api/tasks");
        request.addHeader("X-Forwarded-For", "1.2.3.4");
        MockHttpServletResponse response = response(200);

        interceptor.preHandle(request, response, new Object());
        interceptor.afterCompletion(request, response, new Object(), null);

        assertEquals("10.0.0.1", captureLog().getIp());
    }

    @Test
    @DisplayName("显式信任代理时取 X-Forwarded-For 第一个地址")
    void usesForwardedHeaderWhenTrusted() {
        ReflectionTestUtils.setField(interceptor, "trustProxy", true);
        MockHttpServletRequest request = request("GET", "/api/tasks");
        request.addHeader("X-Forwarded-For", "1.2.3.4, 5.6.7.8");
        MockHttpServletResponse response = response(200);

        interceptor.preHandle(request, response, new Object());
        interceptor.afterCompletion(request, response, new Object(), null);

        assertEquals("1.2.3.4", captureLog().getIp());
    }

    @Test
    @DisplayName("后台路径记录为审计日志，OPTIONS 预检不采集")
    void recordsAuditAndSkipsOptions() {
        MockHttpServletRequest auditRequest = request("GET", "/api/admin/users");
        MockHttpServletResponse auditResponse = response(200);
        interceptor.preHandle(auditRequest, auditResponse, new Object());
        interceptor.afterCompletion(auditRequest, auditResponse, new Object(), null);

        SysLog log = captureLog();
        assertEquals("audit", log.getLogType());

        MockHttpServletRequest optionsRequest = request("OPTIONS", "/api/tasks");
        interceptor.afterCompletion(optionsRequest, response(200), new Object(), null);
        verify(logService, times(1)).saveAsync(any(SysLog.class));
    }

    @Test
    @DisplayName("异常对象优先作为错误信息，查询串与请求体共同进入参数")
    void recordsExceptionMessageAndRequestBody() {
        MockHttpServletRequest request = request("POST", "/api/tasks");
        request.setQueryString("a=1");
        request.setAttribute(CachedBodyFilter.BODY_CONTENT_ATTRIBUTE, "{\"password\":\"secret\"}");
        MockHttpServletResponse response = response(500);
        interceptor.preHandle(request, response, new Object());

        interceptor.afterCompletion(request, response, new Object(), new RuntimeException("boom"));

        SysLog log = captureLog();
        assertEquals("boom", log.getErrorMsg());
        assertTrue(log.getRequestParams().contains("a=1"));
        assertTrue(log.getRequestParams().contains("password"));
    }

    @Test
    @DisplayName("登录日志缺少用户名时回退邮箱，非法用户 ID 不抛异常")
    void loginLogFallsBackToEmailAndIgnoresInvalidId() {
        MockHttpServletRequest request = request("POST", "/api/auth/login");
        request.setAttribute(CachedBodyFilter.BODY_CONTENT_ATTRIBUTE, "{\"email\":\"a@b.com\"}");
        request.setAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE, "{\"data\":{\"id\":\"abc\"}}");
        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        SysLog log = captureLog();
        assertEquals("a@b.com", log.getUserName());
        assertNull(log.getUserId());
    }

    @Test
    @DisplayName("登录请求体格式错误只影响补充用户信息，不影响日志落库")
    void malformedLoginBodyIsTolerated() {
        MockHttpServletRequest request = request("POST", "/api/auth/login");
        request.setAttribute(CachedBodyFilter.BODY_CONTENT_ATTRIBUTE, "not-json");
        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        SysLog log = captureLog();
        assertNull(log.getUserName());
        assertEquals("login", log.getLogType());
    }

    @Test
    @DisplayName("邮箱验证码登录记录中文操作名，空请求体和坏响应体都能容错")
    void emailCodeLoginHandlesMissingBodyAndMalformedResponse() {
        MockHttpServletRequest request = request("POST", "/api/auth/login-by-email-code");
        request.setAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE, "not-json");
        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        SysLog log = captureLog();
        assertEquals("login", log.getLogType());
        assertEquals("邮箱验证码登录", log.getOperation());
        assertNull(log.getUserName());
        assertNull(log.getUserId());
    }

    @Test
    @DisplayName("带 ID 的接口和末尾斜杠路径能匹配到细化模块")
    void regexModuleRuleToleratesTrailingSlash() {
        MockHttpServletRequest request = request("GET", "/api/activities/123/files/");
        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        SysLog log = captureLog();
        assertEquals("活动资料", log.getModule());
    }

    @Test
    @DisplayName("日志采集发生异常时只告警，不影响业务请求")
    void logServiceFailureIsSwallowed() {
        MockHttpServletRequest request = request("GET", "/api/tasks");
        doThrow(new RuntimeException("database down")).when(logService).saveAsync(any(SysLog.class));

        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        verify(logService).saveAsync(any(SysLog.class));
    }

    @Test
    @DisplayName("删除日志接口归类为审计日志")
    void deleteLogsIsAudit() {
        MockHttpServletRequest request = request("DELETE", "/api/logs");
        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        assertEquals("audit", captureLog().getLogType());
    }

    @Test
    @DisplayName("没有 context-path 时路径保持原样")
    void emptyContextPathUsesFullRequestUri() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/tasks");
        request.setRemoteAddr("10.0.0.1");

        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        SysLog log = captureLog();
        assertEquals("/tasks", log.getRequestUri());
        assertEquals("任务", log.getModule());
    }

    @Test
    @DisplayName("异常消息为空时使用异常类型名作为错误信息")
    void exceptionWithoutMessageUsesClassName() {
        MockHttpServletRequest request = request("GET", "/api/tasks");
        interceptor.preHandle(request, response(500), new Object());
        interceptor.afterCompletion(request, response(500), new Object(), new RuntimeException());

        assertEquals("RuntimeException", captureLog().getErrorMsg());
    }

    @Test
    @DisplayName("信任代理但转发头为空时回退连接地址")
    void blankForwardedHeaderFallsBackToRemoteAddress() {
        ReflectionTestUtils.setField(interceptor, "trustProxy", true);
        MockHttpServletRequest request = request("GET", "/api/tasks");
        request.addHeader("X-Forwarded-For", " , 5.6.7.8");
        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        assertEquals("10.0.0.1", captureLog().getIp());
    }

    @Test
    @DisplayName("HTTP 成功但携带异常时仍记录为异常请求")
    void exceptionMarksSuccessfulStatusAsFailed() {
        MockHttpServletRequest request = request("GET", "/api/tasks");
        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), new RuntimeException("boom"));

        SysLog log = captureLog();
        assertEquals("exception", log.getLogType());
        assertEquals(0, log.getSuccess());
        assertEquals("boom", log.getErrorMsg());
    }

    @Test
    @DisplayName("GET 日志接口不按审计日志处理")
    void getLogsIsNotAudit() {
        MockHttpServletRequest request = request("GET", "/api/logs");
        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        assertEquals("api", captureLog().getLogType());
    }

    @Test
    @DisplayName("登录接口已有上下文身份时不再从报文补用户")
    void loginUsesExistingContextIdentity() {
        UserContext.setCurrentUser(1L, List.of("member"), List.of("activity:view"));
        UserContext.setCurrentUserName("admin");
        MockHttpServletRequest request = request("POST", "/api/auth/login");

        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        SysLog log = captureLog();
        assertEquals("admin", log.getUserName());
        assertEquals(1L, log.getUserId());
    }

    @Test
    @DisplayName("失败响应没有错误文案时 errorMsg 为空")
    void failedResponseWithoutMessageHasNoError() {
        MockHttpServletRequest request = request("GET", "/api/tasks");
        request.setAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE, "{\"message\":\"\"}");
        interceptor.preHandle(request, response(500), new Object());
        interceptor.afterCompletion(request, response(500), new Object(), null);

        assertNull(captureLog().getErrorMsg());
    }

    @Test
    @DisplayName("根路径不剥斜杠，模块回退为其他")
    void rootPathUsesFallbackModule() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/");
        request.setRemoteAddr("10.0.0.1");

        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        SysLog log = captureLog();
        assertEquals("/", log.getRequestUri());
        assertEquals("其他", log.getModule());
    }

    @Test
    @DisplayName("信任代理但没有转发头时使用连接地址")
    void trustedProxyWithoutHeaderUsesRemoteAddress() {
        ReflectionTestUtils.setField(interceptor, "trustProxy", true);
        MockHttpServletRequest request = request("GET", "/api/tasks");

        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        assertEquals("10.0.0.1", captureLog().getIp());
    }

    @Test
    @DisplayName("登录报文缺少字段时静默保持为空")
    void missingLoginFieldsStayNull() {
        MockHttpServletRequest request = request("POST", "/api/auth/login");
        request.setAttribute(CachedBodyFilter.BODY_CONTENT_ATTRIBUTE, "{\"other\":1}");
        request.setAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE, "{\"data\":{}}");

        interceptor.preHandle(request, response(200), new Object());
        interceptor.afterCompletion(request, response(200), new Object(), null);

        SysLog log = captureLog();
        assertNull(log.getUserName());
        assertNull(log.getUserId());
    }

    private MockHttpServletRequest request(String method, String uri) {
        MockHttpServletRequest request = new MockHttpServletRequest(method, uri);
        request.setContextPath("/api");
        request.setRemoteAddr("10.0.0.1");
        return request;
    }

    private MockHttpServletResponse response(int status) {
        MockHttpServletResponse response = new MockHttpServletResponse();
        response.setStatus(status);
        return response;
    }

    private SysLog captureLog() {
        ArgumentCaptor<SysLog> captor = ArgumentCaptor.forClass(SysLog.class);
        verify(logService).saveAsync(captor.capture());
        return captor.getValue();
    }
}
