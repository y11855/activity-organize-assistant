package com.aiapp.activityassistant.ai;

import com.aiapp.activityassistant.ai.provider.OllamaProvider;
import com.aiapp.activityassistant.ai.provider.OpenAiProvider;
import com.aiapp.activityassistant.ai.provider.QwenProvider;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 单元测试：AI Provider 路由大小写与非法配置处理。
 */
@ExtendWith(MockitoExtension.class)
class AiProviderRouterTest {

    @Mock
    private OpenAiProvider openAiProvider;
    @Mock
    private OllamaProvider ollamaProvider;
    @Mock
    private QwenProvider qwenProvider;

    private AiProviderRouter router;

    @BeforeEach
    void setUp() {
        router = new AiProviderRouter(openAiProvider, ollamaProvider, qwenProvider);
    }

    @Test
    @DisplayName("按配置路由到 openai、ollama、qwen，大小写不敏感")
    void routesConfiguredProvider() {
        ReflectionTestUtils.setField(router, "provider", "OpenAI");
        assertSame(openAiProvider, router.choose());
        ReflectionTestUtils.setField(router, "provider", "OLLAMA");
        assertSame(ollamaProvider, router.choose());
        ReflectionTestUtils.setField(router, "provider", "Qwen");
        assertSame(qwenProvider, router.choose());
    }

    @Test
    @DisplayName("未知配置抛 AI_CALL_ERROR")
    void unknownProviderIsRejected() {
        ReflectionTestUtils.setField(router, "provider", "unknown");
        BusinessException exception = assertThrows(BusinessException.class, router::choose);
        assertEquals(ResultCode.AI_CALL_ERROR.getCode(), exception.getCode());
    }
}
