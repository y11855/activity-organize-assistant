package com.aiapp.activityassistant.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：JWT 签发、验签、篡改与密钥校验。
 */
class JwtServiceTest {

    private static final String SECRET = "01234567890123456789012345678901";

    private final JwtService jwtService = new JwtService(SECRET, Duration.ofHours(1));

    @Test
    void issuesThreePartJwtThatParsesBackToUserId() {
        String token = jwtService.issue(7L);

        assertNotNull(token);
        assertEquals(3, token.split("\\.").length);
        assertEquals(7L, jwtService.parseUserId(token));
    }

    @Test
    void rejectsTamperedJwt() {
        String token = jwtService.issue(7L);

        assertNull(jwtService.parseUserId(token + "x"));
    }

    @Test
    void rejectsMalformedAndBlankToken() {
        assertNull(jwtService.parseUserId(null));
        assertNull(jwtService.parseUserId(" "));
        assertNull(jwtService.parseUserId("not-a-jwt"));
    }

    @Test
    void rejectsJwtSignedByAnotherSecret() {
        JwtService other = new JwtService("abcdefghijklmnopqrstuvwxyz123456", Duration.ofHours(1));
        String token = other.issue(7L);

        assertNull(jwtService.parseUserId(token));
    }

    @Test
    void rejectsSecretShorterThan32Bytes() {
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> new JwtService("too-short", Duration.ofHours(1)));

        assertTrue(exception.getMessage().contains("32"));
    }

    @Test
    void convenienceConstructorUsesHourBasedExpiration() {
        JwtService hourBased = new JwtService(SECRET, 1L);

        assertNotNull(hourBased.issue(7L));
    }

    @Test
    void rejectsZeroOrNegativeExpiration() {
        IllegalArgumentException zero = assertThrows(IllegalArgumentException.class,
                () -> new JwtService(SECRET, Duration.ZERO));
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class,
                () -> new JwtService(SECRET, Duration.ofMinutes(-1)));

        assertTrue(zero.getMessage().contains("有效期"));
        assertTrue(negative.getMessage().contains("有效期"));
    }
}
