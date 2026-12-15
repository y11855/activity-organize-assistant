package com.aiapp.activityassistant.common.log;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.MethodParameter;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：响应体采集 Advice 的对象/字节流处理。
 */
@ExtendWith(MockitoExtension.class)
class LogResponseAdviceTest {

    @Mock
    private ObjectMapper objectMapper;

    private LogResponseAdvice advice;

    @BeforeEach
    void setUp() {
        advice = new LogResponseAdvice(objectMapper);
    }

    @Test
    @DisplayName("所有控制器返回都支持采集")
    void supportsAllReturnTypes() {
        assertTrue(advice.supports(mock(MethodParameter.class), String.class));
    }

    @Test
    @DisplayName("普通对象序列化后写入请求属性，原始响应体保持不变")
    void recordsSerializedBody() throws Exception {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest();
        ServletServerHttpRequest request = new ServletServerHttpRequest(servletRequest);
        Object body = new Object();
        when(objectMapper.writeValueAsString(body)).thenReturn("{\"ok\":true}");

        Object result = advice.beforeBodyWrite(body, mock(MethodParameter.class), null,
                String.class, request, mock(org.springframework.http.server.ServerHttpResponse.class));

        assertSame(body, result);
        assertEquals("{\"ok\":true}", servletRequest.getAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE));
    }

    @Test
    @DisplayName("二进制或空响应不采集，序列化异常也不影响返回")
    void skipsBinaryAndSwallowsSerializationFailure() throws Exception {
        MockHttpServletRequest servletRequest = new MockHttpServletRequest();
        ServletServerHttpRequest request = new ServletServerHttpRequest(servletRequest);
        byte[] bytes = new byte[]{1, 2};

        assertSame(bytes, advice.beforeBodyWrite(bytes, mock(MethodParameter.class), null,
                byte[].class, request, mock(org.springframework.http.server.ServerHttpResponse.class)));
        org.junit.jupiter.api.Assertions.assertNull(
                servletRequest.getAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE));

        Object body = new Object();
        when(objectMapper.writeValueAsString(body)).thenThrow(new RuntimeException("bad"));
        assertSame(body, advice.beforeBodyWrite(body, mock(MethodParameter.class), null,
                String.class, request, mock(org.springframework.http.server.ServerHttpResponse.class)));
    }

    @Test
    @DisplayName("非 Servlet 请求不采集响应体")
    void ignoresNonServletRequest() {
        Object body = new Object();
        assertSame(body, advice.beforeBodyWrite(body, mock(MethodParameter.class), null,
                String.class, mock(org.springframework.http.server.ServerHttpRequest.class),
                mock(org.springframework.http.server.ServerHttpResponse.class)));
    }
}
