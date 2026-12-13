package com.aiapp.activityassistant.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;

/**
 * 上传文件访问地址签名器：给 {@code /uploads/**} 下的文件生成带过期时间的 HMAC 签名地址。
 *
 * 上传目录仍由静态资源映射提供，但 {@link MediaSignatureFilter} 会校验每个请求的
 * {@code exp}（过期时间）与 {@code sig}（HMAC-SHA256 签名），因此脱离签名无法直接下载，
 * 弥补「/uploads/** 匿名放行 + 不可猜测 URL」的越权风险。
 *
 * 签名内容为「相对路径 + 过期时间」，路径被篡改或过期后校验一律失败。
 */
@Component
public class MediaUrlSigner {

    /** 签名参数：过期时间（秒级时间戳） */
    public static final String PARAM_EXP = "exp";
    /** 签名参数：HMAC 签名值 */
    public static final String PARAM_SIG = "sig";

    private static final String HMAC_ALGORITHM = "HmacSHA256";

    /** 签名密钥：默认值仅供本地开发，生产必须用环境变量 APP_MEDIA_SIGN_SECRET 覆盖 */
    private final byte[] secret;
    /** 签名有效期（秒） */
    private final long ttlSeconds;

    public MediaUrlSigner(
            @Value("${app.media.sign-secret:dev-only-media-sign-secret}") String secret,
            @Value("${app.media.sign-ttl-seconds:2592000}") long ttlSeconds) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds;
    }

    /**
     * 为上传目录下的相对路径生成可直接访问的地址。
     *
     * @param relativePath 相对 {@code app.upload-dir} 的路径，例如 {@code activity-files/202612/x.pdf}
     * @return 形如 {@code /api/uploads/xxx?exp=...&sig=...} 的地址
     */
    public String sign(String relativePath) {
        String path = normalize(relativePath);
        long expireAt = System.currentTimeMillis() / 1000 + ttlSeconds;
        return "/api/uploads/" + path + "?" + PARAM_EXP + "=" + expireAt
                + "&" + PARAM_SIG + "=" + hmac(path, expireAt);
    }

    /**
     * 校验签名：参数齐全、未过期且签名一致才放行。
     *
     * @param relativePath 实际请求的相对路径
     * @param exp 请求携带的过期时间
     * @param sig 请求携带的签名
     * @return 是否通过校验
     */
    public boolean verify(String relativePath, String exp, String sig) {
        if (relativePath == null || exp == null || sig == null) {
            return false;
        }
        long expireAt;
        try {
            expireAt = Long.parseLong(exp.trim());
        } catch (NumberFormatException e) {
            return false;
        }
        if (expireAt < System.currentTimeMillis() / 1000) {
            return false;
        }
        byte[] expected = hmac(normalize(relativePath), expireAt).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, sig.trim().getBytes(StandardCharsets.UTF_8));
    }

    /** 统一分隔符，避免 Windows 侧写入的反斜杠导致签名与请求路径不一致 */
    private String normalize(String path) {
        return path == null ? "" : path.replace('\\', '/');
    }

    private String hmac(String path, long expireAt) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            byte[] raw = mac.doFinal((path + "|" + expireAt).getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("生成媒体访问签名失败", e);
        }
    }
}
