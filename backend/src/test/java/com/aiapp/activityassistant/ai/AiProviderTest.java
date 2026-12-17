package com.aiapp.activityassistant.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 单元测试：AI Provider 接口的默认流式与多轮降级行为。
 */
class AiProviderTest {

    @Test
    @DisplayName("未覆盖流式方法时退化为单轮同步调用")
    void streamChatFallsBackToChat() {
        AiProvider provider = singleTurnProvider();

        assertEquals("answer", provider.streamChat("system", "question"));
    }

    @Test
    @DisplayName("未适配多轮消息的 Provider 抛出 UnsupportedOperationException")
    void multiTurnChatIsUnsupportedByDefault() {
        AiProvider provider = singleTurnProvider();

        assertThrows(UnsupportedOperationException.class,
                () -> provider.chat(List.of(AiMessage.user("question"))));
    }

    private AiProvider singleTurnProvider() {
        return new AiProvider() {
            @Override
            public String chat(String systemPrompt, String userPrompt) {
                return "answer";
            }

            @Override
            public String name() {
                return "test";
            }
        };
    }
}
