package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.redis.RedisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：登录 token 的签发、解析、续期与吊销。
 */
@ExtendWith(MockitoExtension.class)
class TokenServiceTest {

    @Mock
    private RedisService redisService;

    private TokenService tokenService;

    @BeforeEach
    void setUp() {
        tokenService = new TokenService(redisService);
    }

    @Test
    void issueStoresTokenAndUserTokenIndex() {
        String token = tokenService.issue(7L);

        assertNotNull(token);
        assertEquals(32, token.length());

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(redisService).set(keyCaptor.capture(), eq("7"), eq(Duration.ofHours(24)));
        String tokenKey = keyCaptor.getValue();
        assertTrue(tokenKey.startsWith("login:token:"));
        assertEquals(token, tokenKey.substring("login:token:".length()));

        verify(redisService).sAdd("login:user-tokens:7", token);
        verify(redisService).expire("login:user-tokens:7", Duration.ofHours(24));
    }

    @Test
    void resolveUserIdReturnsUserIdAndRenewsTtl() {
        when(redisService.get("login:token:abc")).thenReturn("7");

        Long userId = tokenService.resolveUserId("abc");

        assertEquals(7L, userId);
        verify(redisService).expire("login:token:abc", Duration.ofHours(24));
    }

    @Test
    void resolveUserIdReturnsNullForMissingToken() {
        when(redisService.get("login:token:missing")).thenReturn(null);

        assertNull(tokenService.resolveUserId("missing"));
        verify(redisService, never()).expire(anyString(), any(Duration.class));
    }

    @Test
    void resolveUserIdReturnsNullForBlankTokenWithoutRedisCall() {
        assertNull(tokenService.resolveUserId(null));
        assertNull(tokenService.resolveUserId("   "));

        verifyNoInteractions(redisService);
    }

    @Test
    void revokeDeletesTokenAndRemovesItFromUserIndex() {
        when(redisService.get("login:token:abc")).thenReturn("7");

        tokenService.revoke("abc");

        verify(redisService).delete("login:token:abc");
        verify(redisService).sRemove("login:user-tokens:7", "abc");
    }

    @Test
    void revokeAllDeletesEveryTokenOfTheUser() {
        Set<Object> tokens = new HashSet<>();
        tokens.add("a");
        tokens.add("b");
        when(redisService.sMembers("login:user-tokens:7")).thenReturn(tokens);

        tokenService.revokeAll(7L);

        verify(redisService).delete("login:token:a");
        verify(redisService).delete("login:token:b");
        verify(redisService).delete("login:user-tokens:7");
    }

    @Test
    void revokeAllIgnoresNullUserId() {
        tokenService.revokeAll(null);

        verifyNoInteractions(redisService);
    }
}
