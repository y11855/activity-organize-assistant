package com.aiapp.activityassistant.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：上传文件地址签名器的签发与校验。
 *
 * <p>覆盖正常访问、路径篡改、签名篡改、过期与参数缺失五类场景，
 * 对应 MediaSignatureFilter 放行与拒绝的分支。</p>
 */
class MediaUrlSignerTest {

    private static final String SECRET = "unit-test-secret";
    private static final long TTL = 600L;

    private final MediaUrlSigner signer = new MediaUrlSigner(SECRET, TTL);

    @Test
    @DisplayName("自己签发的地址可以通过校验")
    void signedUrlVerifies() {
        String path = "activity-files/202612/report.pdf";
        String url = signer.sign(path);

        assertTrue(url.startsWith("/api/uploads/" + path + "?"));
        assertTrue(signer.verify(path, paramOf(url, MediaUrlSigner.PARAM_EXP),
                paramOf(url, MediaUrlSigner.PARAM_SIG)));
    }

    @Test
    @DisplayName("路径被篡改后签名失效")
    void tamperedPathFails() {
        String url = signer.sign("chat-media/202612/a.png");
        String exp = paramOf(url, MediaUrlSigner.PARAM_EXP);
        String sig = paramOf(url, MediaUrlSigner.PARAM_SIG);

        assertFalse(signer.verify("chat-media/202612/b.png", exp, sig));
        assertFalse(signer.verify("activity-files/202612/a.png", exp, sig));
    }

    @Test
    @DisplayName("签名值被篡改后校验失败")
    void tamperedSignatureFails() {
        String url = signer.sign("chat-media/a.png");
        String exp = paramOf(url, MediaUrlSigner.PARAM_EXP);

        assertFalse(signer.verify("chat-media/a.png", exp, "not-the-real-signature"));
    }

    @Test
    @DisplayName("过期时间早于当前时间时拒绝，即使签名本身正确")
    void expiredUrlFails() {
        MediaUrlSigner shortLived = new MediaUrlSigner(SECRET, -1L);
        String url = shortLived.sign("chat-media/a.png");

        assertFalse(shortLived.verify("chat-media/a.png", paramOf(url, MediaUrlSigner.PARAM_EXP),
                paramOf(url, MediaUrlSigner.PARAM_SIG)));
    }

    @Test
    @DisplayName("参数缺失或非数字时拒绝")
    void missingOrInvalidParamsFail() {
        String url = signer.sign("chat-media/a.png");
        String exp = paramOf(url, MediaUrlSigner.PARAM_EXP);
        String sig = paramOf(url, MediaUrlSigner.PARAM_SIG);

        assertFalse(signer.verify(null, exp, sig));
        assertFalse(signer.verify("chat-media/a.png", null, sig));
        assertFalse(signer.verify("chat-media/a.png", exp, null));
        assertFalse(signer.verify("chat-media/a.png", "abc", sig));
    }

    @Test
    @DisplayName("反斜杠路径被统一为斜杠后仍可通过校验")
    void normalizesBackslash() {
        String url = signer.sign("chat-media\\202612\\a.png");

        assertTrue(url.contains("chat-media/202612/a.png"));
        assertTrue(signer.verify("chat-media/202612/a.png", paramOf(url, MediaUrlSigner.PARAM_EXP),
                paramOf(url, MediaUrlSigner.PARAM_SIG)));
    }

    @Test
    @DisplayName("不同密钥签发的地址互不通过")
    void differentSecretFails() {
        MediaUrlSigner other = new MediaUrlSigner("another-secret", TTL);
        String url = other.sign("chat-media/a.png");

        assertFalse(signer.verify("chat-media/a.png", paramOf(url, MediaUrlSigner.PARAM_EXP),
                paramOf(url, MediaUrlSigner.PARAM_SIG)));
    }

    /** 从签名地址中取出指定查询参数的值 */
    private String paramOf(String url, String name) {
        int start = url.indexOf(name + "=");
        if (start < 0) {
            return null;
        }
        int from = start + name.length() + 1;
        int end = url.indexOf('&', from);
        return end < 0 ? url.substring(from) : url.substring(from, end);
    }
}
