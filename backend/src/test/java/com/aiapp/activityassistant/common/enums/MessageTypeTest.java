package com.aiapp.activityassistant.common.enums;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 单元测试：站内消息类型的编码、展示名与未知编码兜底。
 */
class MessageTypeTest {

    @Test
    @DisplayName("消息类型编码能映射到展示名")
    void codeAndLabelAreExposed() {
        assertEquals("activity_joined", MessageType.ACTIVITY_JOINED.getCode());
        assertEquals("活动参与", MessageType.ACTIVITY_JOINED.getLabel());
        assertEquals("资料更新", MessageType.labelOf("file_upload"));
    }

    @Test
    @DisplayName("未知消息编码回退为系统通知")
    void unknownCodeFallsBackToSystemLabel() {
        assertEquals("系统通知", MessageType.labelOf("unknown"));
        assertEquals("系统通知", MessageType.labelOf(null));
    }
}
