package com.aiapp.activityassistant.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.UUID;

/**
 * JWT 签发与验签服务。
 *
 * <p>token 使用 HS256 签名，只包含 userId、jti、签发/过期时间；
 * Redis 仍保存会话和用户 token 集合，因此 JWT 到期前也可以通过删 Redis 主动吊销。</p>
 */
@Slf4j
@Component
public class JwtService {

    private static final String ISSUER = "activity-assistant";
    /** HS256 要求密钥至少 256 位，即 32 字节 */
    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final Duration expiration;

    /**
     * Spring 注入构造器：配置从 application-{profile}.yml 的 app.jwt 读取。
     */
    @Autowired
    public JwtService(@Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.expiration-hours:168}") long expirationHours) {
        this(secret, Duration.ofHours(expirationHours));
    }

    /**
     * 测试/显式构造用：允许直接指定密钥与有效期。
     */
    JwtService(String secret, Duration expiration) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("JWT 密钥至少需要 32 字节，请通过 JWT_SECRET 配置");
        }
        if (expiration == null || expiration.isNegative() || expiration.isZero()) {
            throw new IllegalArgumentException("JWT 有效期必须大于 0");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expiration = expiration;
    }

    /**
     * 为用户签发 JWT。
     *
     * @param userId 用户主键，写入 subject
     * @return JWT（a.b.c 三段）
     */
    public String issue(Long userId) {
        Date now = new Date();
        Date expiresAt = new Date(now.getTime() + expiration.toMillis());
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(String.valueOf(userId))
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiration(expiresAt)
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /**
     * 验签并解析用户 ID。
     *
     * @param token 前端提交的 JWT
     * @return 合法且未过期时返回用户 ID；签名错误、格式错误或过期返回 null
     */
    public Long parseUserId(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(ISSUER)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return Long.valueOf(claims.getSubject());
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("JWT 校验失败: {}", e.getMessage());
            return null;
        }
    }
}
