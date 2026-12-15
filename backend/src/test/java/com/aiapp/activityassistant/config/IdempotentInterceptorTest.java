package com.aiapp.activityassistant.config;

import cn.hutool.crypto.digest.DigestUtil;
import com.aiapp.activityassistant.common.annotation.Idempotent;
import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.result.ResultCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：幂等注解拦截、请求摘要 key 与重复提交拒绝。
 */
@ExtendWith(MockitoExtension.class)
class IdempotentInterceptorTest {

    @Mock
    private RedisService redisService;

    private IdempotentInterceptor interceptor;

    @BeforeEach
    void setUp() {
        interceptor = new IdempotentInterceptor(redisService);
        UserContext.setCurrentUser(1L, List.of("member"), List.of("activity:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("非控制器方法和未标注注解的方法直接放行")
    void nonControllerAndUnannotatedAreAllowed() throws Exception {
        assertTrue(interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(),
                "not-a-handler"));

        HandlerMethod handler = handler("plain");
        assertTrue(interceptor.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(),
                handler));
        verifyNoInteractions(redisService);
    }

    @Test
    @DisplayName("标注注解时按 prefix、用户和请求摘要抢占 Redis 锁")
    void annotatedMethodAcquiresRedisKey() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/activities/1/join");
        request.setQueryString("x=1");
        request.setAttribute(CachedBodyFilter.BODY_DIGEST_ATTRIBUTE, "digest");
        HandlerMethod handler = handler("join");
        Duration ttl = Duration.ofSeconds(7);
        when(redisService.setIfAbsent(anyString(), eq("1"), eq(ttl))).thenReturn(true);

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), handler));

        String raw = "POST|/activities/1/join|x=1|digest";
        String expected = "idem:join:1:" + DigestUtil.sha256Hex(raw);
        verify(redisService).setIfAbsent(expected, "1", ttl);
    }

    @Test
    @DisplayName("没有请求体摘要时回退 X-Request-Id，未配置 prefix 时使用方法名")
    void fallsBackToRequestIdAndMethodName() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/activities/2/join");
        request.addHeader("X-Request-Id", "req-1");
        HandlerMethod handler = handler("defaultAction");
        when(redisService.setIfAbsent(anyString(), eq("1"), eq(Duration.ofSeconds(5))))
                .thenReturn(true);

        assertTrue(interceptor.preHandle(request, new MockHttpServletResponse(), handler));

        String raw = "POST|/activities/2/join||req-1";
        String expected = "idem:defaultAction:1:" + DigestUtil.sha256Hex(raw);
        verify(redisService).setIfAbsent(expected, "1", Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("抢占失败时抛 FREQUENT_OPERATION")
    void duplicateRequestIsRejected() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/activities/1/join");
        HandlerMethod handler = handler("join");
        when(redisService.setIfAbsent(anyString(), eq("1"), eq(Duration.ofSeconds(7))))
                .thenReturn(false);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> interceptor.preHandle(request, new MockHttpServletResponse(), handler));

        assertEquals(ResultCode.FREQUENT_OPERATION.getCode(), exception.getCode());
    }

    private HandlerMethod handler(String methodName) throws Exception {
        Method method = TestController.class.getMethod(methodName);
        return new HandlerMethod(new TestController(), method);
    }

    @SuppressWarnings("unused")
    private static class TestController {

        @Idempotent(prefix = "join", ttl = 7)
        public void join() {
        }

        @Idempotent
        public void defaultAction() {
        }

        public void plain() {
        }
    }
}
