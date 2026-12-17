package com.aiapp.activityassistant.ai.provider;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 单元测试：OpenAI Provider 的厂商标识与未实现调用保护。
 */
class OpenAiProviderTest {

    @Test
    @DisplayName("厂商标识为 openai")
    void nameIsOpenAi() {
        assertEquals("openai", new OpenAiProvider().name());
    }

    @Test
    @DisplayName("尚未实现的对话调用明确抛出 UnsupportedOperationException")
    void chatIsNotImplementedYet() {
        OpenAiProvider provider = new OpenAiProvider();

        assertThrows(UnsupportedOperationException.class, () -> provider.chat("system", "user"));
    }
}
