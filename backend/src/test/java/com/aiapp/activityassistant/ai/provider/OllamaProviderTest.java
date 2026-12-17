package com.aiapp.activityassistant.ai.provider;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 单元测试：Ollama Provider 的厂商标识与未实现调用保护。
 */
class OllamaProviderTest {

    @Test
    @DisplayName("厂商标识为 ollama")
    void nameIsOllama() {
        assertEquals("ollama", new OllamaProvider().name());
    }

    @Test
    @DisplayName("尚未实现的对话调用明确抛出 UnsupportedOperationException")
    void chatIsNotImplementedYet() {
        OllamaProvider provider = new OllamaProvider();

        assertThrows(UnsupportedOperationException.class, () -> provider.chat("system", "user"));
    }
}
