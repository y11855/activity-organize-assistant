package com.aiapp.activityassistant.common.utils;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;

import java.util.regex.Pattern;

/**
 * 密码强度策略：长度 8-20 位，且必须同时包含字母与数字。
 *
 * 注册、重置密码、后台新建/重置用户密码共用同一规则，
 * 避免各入口策略不一致导致弱口令从旁路写入。
 */
public final class PasswordPolicy {

    private static final int MIN_LENGTH = 8;
    private static final int MAX_LENGTH = 20;
    private static final Pattern LETTER = Pattern.compile("[A-Za-z]");
    private static final Pattern DIGIT = Pattern.compile("\\d");

    private PasswordPolicy() {
    }

    /**
     * 校验明文密码强度。
     *
     * @param rawPassword 解密后的明文密码
     * @throws BusinessException 长度或字符组成不符合要求时抛出
     */
    public static void validate(String rawPassword) {
        if (rawPassword == null || rawPassword.length() < MIN_LENGTH || rawPassword.length() > MAX_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "密码长度需为 " + MIN_LENGTH + "-" + MAX_LENGTH + " 位");
        }
        if (!LETTER.matcher(rawPassword).find() || !DIGIT.matcher(rawPassword).find()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "密码需同时包含字母和数字");
        }
    }
}
