package com.aiapp.activityassistant.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 单元测试：AI 多轮消息的三种角色工厂方法。
 */
class AiMessageTest {

    @Test
    @DisplayName("system、user、assistant 工厂写入固定角色并保留内容")
    void factoryMethodsSetRoleAndContent() {
        assertEquals("system", AiMessage.system("规则").role());
        assertEquals("规则", AiMessage.system("规则").content());
        assertEquals("user", AiMessage.user("问题").role());
        assertEquals("问题", AiMessage.user("问题").content());
        assertEquals("assistant", AiMessage.assistant("回答").role());
        assertEquals("回答", AiMessage.assistant("回答").content());
    }
}
