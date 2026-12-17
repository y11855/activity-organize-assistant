package com.aiapp.activityassistant.common.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：活动标签的编码校验、展示名与未知值兜底。
 */
class ActivityTagTest {

    @Test
    @DisplayName("标签编码能映射到中文展示名并暴露原始编码")
    void codeAndLabelAreExposed() {
        assertEquals("sports", ActivityTag.SPORTS.getCode());
        assertEquals("运动", ActivityTag.SPORTS.getLabel());
        assertEquals("公益", ActivityTag.labelOf("public_welfare"));
    }

    @Test
    @DisplayName("合法编码通过校验，空值与未知编码被拒绝")
    void validityRejectsNullAndUnknownCodes() {
        assertTrue(ActivityTag.isValid("sports"));
        assertTrue(ActivityTag.isValid("other"));
        assertFalse(ActivityTag.isValid(null));
        assertFalse(ActivityTag.isValid("unknown"));
        assertFalse(ActivityTag.isValid(""));
    }

    @Test
    @DisplayName("未知标签返回空字符串而不是抛异常")
    void labelOfUnknownCodeReturnsEmptyString() {
        assertEquals("", ActivityTag.labelOf("unknown"));
        assertEquals("", ActivityTag.labelOf(null));
    }
}
