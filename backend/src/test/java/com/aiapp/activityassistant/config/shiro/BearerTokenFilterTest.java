package com.aiapp.activityassistant.config.shiro;

import org.apache.shiro.authc.AuthenticationToken;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：BearerTokenFilter 的请求头解析与缺 token 时的 401 响应。
 */
class BearerTokenFilterTest {

    private final BearerTokenFilter filter = new BearerTokenFilter();

    @Test
    void parsesBearerTokenFromAuthorizationHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer abc123");

        AuthenticationToken token = filter.createToken(request, new MockHttpServletResponse());

        assertNotNull(token);
        assertEquals("abc123", token.getPrincipal());
    }

    @Test
    void returnsNullWhenAuthorizationHeaderIsMissingOrMalformed() {
        MockHttpServletRequest missingHeader = new MockHttpServletRequest();
        MockHttpServletRequest malformedHeader = new MockHttpServletRequest();
        malformedHeader.addHeader("Authorization", "Token abc123");

        assertNull(filter.createToken(missingHeader, new MockHttpServletResponse()));
        assertNull(filter.createToken(malformedHeader, new MockHttpServletResponse()));
    }

    @Test
    void missingTokenWrites401Response() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean allowed = filter.onAccessDenied(request, response);

        assertFalse(allowed);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"code\":401"));
    }
}
