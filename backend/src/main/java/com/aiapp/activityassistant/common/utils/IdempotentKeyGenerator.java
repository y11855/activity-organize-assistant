package com.aiapp.activityassistant.common.utils;

import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * 幂等控制（工具类）：基于业务参数生成 SHA-256 幂等键。
 *
 * <p>同一组参数必然得到同一键，便于用 Redis 原子抢占做防重；参数顺序参与计算，
 * 调用方需保证拼接顺序稳定，否则同样的业务请求会生成不同键而失效。</p>
 */
@Component
public class IdempotentKeyGenerator {

    /**
     * 基于业务参数生成稳定的幂等键。
     *
     * @param parts 参与摘要的业务参数，按固定顺序传入
     * @return 64 位十六进制摘要
     */
    public String generate(String... parts) {
        String raw = String.join("|", parts);
        return sha256(raw);
    }

    /** 计算 SHA-256 摘要；算法不可用时降级为 hashCode，保证方法不抛异常 */
    private String sha256(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes());
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            return String.valueOf(input.hashCode());
        }
    }
}
