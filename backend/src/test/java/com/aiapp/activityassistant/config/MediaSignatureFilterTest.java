package com.aiapp.activityassistant.config;

import com.aiapp.activityassistant.config.MediaSignatureFilter;
import com.aiapp.activityassistant.config.MediaUrlSigner;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：上传文件访问签名过滤器。
 */
@ExtendWith(MockitoExtension.class)
class MediaSignatureFilterTest {

    @Mock
    private MediaUrlSigner mediaUrlSigner;
    @Mock
    private FilterChain chain;

    private MediaSignatureFilter filter;

    @BeforeEach
    void setUp() {
        filter = new MediaSignatureFilter(mediaUrlSigner);
    }

    @Test
    @DisplayName("签名有效时放行，无效时返回 403")
    void checksSignatureForUploadRequests() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/uploads/a.png");
        request.setContextPath("/api");
        request.setParameter(MediaUrlSigner.PARAM_EXP, "1");
        request.setParameter(MediaUrlSigner.PARAM_SIG, "sig");
        MockHttpServletResponse response = new MockHttpServletResponse();
        when(mediaUrlSigner.verify("a.png", "1", "sig")).thenReturn(true);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);

        MockHttpServletRequest badRequest = new MockHttpServletRequest("GET", "/api/uploads/a.png");
        badRequest.setContextPath("/api");
        badRequest.setParameter(MediaUrlSigner.PARAM_EXP, "1");
        badRequest.setParameter(MediaUrlSigner.PARAM_SIG, "bad");
        MockHttpServletResponse badResponse = new MockHttpServletResponse();
        when(mediaUrlSigner.verify("a.png", "1", "bad")).thenReturn(false);

        filter.doFilter(badRequest, badResponse, chain);

        verify(chain, never()).doFilter(badRequest, badResponse);
        org.junit.jupiter.api.Assertions.assertEquals(HttpServletResponse.SC_FORBIDDEN,
                badResponse.getStatus());
    }

    @Test
    @DisplayName("非上传路径直接放行")
    void ignoresNonUploadRequests() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/activities");
        request.setContextPath("/api");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(mediaUrlSigner, never()).verify(org.mockito.ArgumentMatchers.anyString(),
                org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }
}
