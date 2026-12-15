package com.aiapp.activityassistant.config;

import cn.hutool.crypto.digest.DigestUtil;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 单元测试：JSON 请求体缓存、摘要计算与重复读取包装。
 */
class CachedBodyFilterTest {

    @Test
    @DisplayName("JSON 请求体被缓存、摘要写入属性且包装后可重复读取")
    void cachesJsonBody() throws Exception {
        CachedBodyFilter filter = new CachedBodyFilter();
        String body = "{\"name\":\"测试\"}";
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/test");
        request.setContentType("application/json");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        ArgumentCaptor<ServletRequest> captor = ArgumentCaptor.forClass(ServletRequest.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(captor.capture(), any());
        assertEquals(DigestUtil.sha256Hex(body.getBytes(StandardCharsets.UTF_8)),
                request.getAttribute(CachedBodyFilter.BODY_DIGEST_ATTRIBUTE));
        assertEquals(body, request.getAttribute(CachedBodyFilter.BODY_CONTENT_ATTRIBUTE));
        HttpServletRequest wrapped = (HttpServletRequest) captor.getValue();
        assertEquals(body, new String(wrapped.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        assertTrue(wrapped.getContentLength() > 0);
    }

    @Test
    @DisplayName("非 JSON 请求直接放行，不读取请求体")
    void skipsNonJsonRequest() throws Exception {
        CachedBodyFilter filter = new CachedBodyFilter();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/upload");
        request.setContentType("multipart/form-data");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        org.junit.jupiter.api.Assertions.assertNull(
                request.getAttribute(CachedBodyFilter.BODY_DIGEST_ATTRIBUTE));
    }
}
