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
