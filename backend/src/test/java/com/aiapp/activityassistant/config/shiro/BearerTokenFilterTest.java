package com.aiapp.activityassistant.config.shiro;

import com.aiapp.activityassistant.common.context.UserContext;
import org.apache.shiro.authc.AuthenticationException;
import org.apache.shiro.authc.AuthenticationToken;
import org.apache.shiro.subject.Subject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 单元测试：BearerTokenFilter 的请求头解析与缺 token 时的 401 响应。
 */
class BearerTokenFilterTest {

    private final BearerTokenFilter filter = new BearerTokenFilter();

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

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
    void loginSuccessWritesUserContext() {
        LoginUser loginUser = new LoginUser(1L, "admin", List.of("admin"),
                Set.of("activity:view"));
        Subject subject = mock(Subject.class);
        when(subject.getPrincipal()).thenReturn(loginUser);

        assertTrue(filter.onLoginSuccess(null, subject,
                new MockHttpServletRequest(), new MockHttpServletResponse()));
        assertEquals(1L, UserContext.getCurrentUserIdOrNull());
        assertEquals("admin", UserContext.getCurrentUserName());
    }

    @Test
    void loginFailureWrites401Response() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();

        boolean result = filter.onLoginFailure(null, new AuthenticationException("token 无效"),
                new MockHttpServletRequest(), response);

        assertFalse(result);
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("token 无效"));
    }

    @Test
    void accessIsAlwaysDelegatedToTokenCheck() {
        assertFalse(filter.isAccessAllowed(new MockHttpServletRequest(),
                new MockHttpServletResponse(), null));
    }

    @Test
    void filterClearsThreadContext() throws Exception {
        UserContext.setCurrentUser(9L, List.of("member"), List.of("activity:view"));

        filter.doFilterInternal(new MockHttpServletRequest(), new MockHttpServletResponse(),
                (request, response) -> { });

        assertNull(UserContext.getCurrentUserIdOrNull());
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
