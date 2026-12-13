package com.aiapp.activityassistant.common.utils;

import com.aiapp.activityassistant.common.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 单元测试：密码强度策略（8-20 位且同时包含字母与数字）。
 *
 * <p>该策略被注册、重置密码、后台建户三个入口共用，用例覆盖长度边界与字符组成两类约束。</p>
 */
class PasswordPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {"abc12345", "A1234567", "a1b2c3d4e5f6g7h8i9j0", "Test1234"})
    @DisplayName("合法密码：字母数字组合且长度在 8-20 之间")
    void acceptsValidPassword(String password) {
        assertDoesNotThrow(() -> PasswordPolicy.validate(password));
    }

    @Test
    @DisplayName("长度不足 8 位时拒绝")
    void rejectsTooShort() {
        BusinessException e = assertThrows(BusinessException.class, () -> PasswordPolicy.validate("abc1234"));
        assertEquals("密码长度需为 8-20 位", e.getMessage());
    }

    @Test
    @DisplayName("长度超过 20 位时拒绝")
    void rejectsTooLong() {
        BusinessException e = assertThrows(BusinessException.class,
                () -> PasswordPolicy.validate("a1234567890123456789x"));
        assertEquals("密码长度需为 8-20 位", e.getMessage());
    }

    @Test
    @DisplayName("纯字母密码拒绝")
    void rejectsLettersOnly() {
        BusinessException e = assertThrows(BusinessException.class, () -> PasswordPolicy.validate("abcdefgh"));
        assertEquals("密码需同时包含字母和数字", e.getMessage());
    }

    @Test
    @DisplayName("纯数字密码拒绝")
    void rejectsDigitsOnly() {
        BusinessException e = assertThrows(BusinessException.class, () -> PasswordPolicy.validate("12345678"));
        assertEquals("密码需同时包含字母和数字", e.getMessage());
    }

    @Test
    @DisplayName("空密码按长度不足处理")
    void rejectsNull() {
        BusinessException e = assertThrows(BusinessException.class, () -> PasswordPolicy.validate(null));
        assertEquals("密码长度需为 8-20 位", e.getMessage());
    }
}
