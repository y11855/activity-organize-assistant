package com.aiapp.activityassistant.ai.provider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 单元测试：通义千问 Provider 的配置校验与响应解析。
 */
class QwenProviderTest {

    private QwenProvider provider;

    @BeforeEach
    void setUp() {
        provider = new QwenProvider();
        ReflectionTestUtils.setField(provider, "model", "qwen-plus");
        ReflectionTestUtils.setField(provider, "timeout", 5000L);
    }

    @Test
    @DisplayName("未配置 API Key 时直接抛异常")
    void missingApiKeyFails() {
        ReflectionTestUtils.setField(provider, "apiKey", " ");

        assertThrows(IllegalStateException.class, () -> provider.chat("system", "user"));
    }

    @Test
    @DisplayName("正确解析 DashScope 返回的 output.choices[0].message.content")
    void parsesQwenResponse() {
        ReflectionTestUtils.setField(provider, "apiKey", "key");
        WebClient client = webClientWithBody(
                "{\"output\":{\"choices\":[{\"message\":{\"content\":\"你好\"}}]}}");
        ReflectionTestUtils.setField(provider, "webClient", client);

        assertEquals("你好", provider.chat("system", "user"));
    }

    @Test
    @DisplayName("返回内容为空时抛出运行时异常")
    void emptyContentFails() {
        ReflectionTestUtils.setField(provider, "apiKey", "key");
        WebClient client = webClientWithBody(
                "{\"output\":{\"choices\":[{\"message\":{\"content\":\"\"}}]}}");
        ReflectionTestUtils.setField(provider, "webClient", client);

        assertThrows(RuntimeException.class, () -> provider.chat("system", "user"));
    }

    @Test
    @DisplayName("厂商标识为 qwen")
    void nameIsQwen() {
        assertEquals("qwen", provider.name());
    }

    private WebClient webClientWithBody(String body) {
        return WebClient.builder().exchangeFunction(request -> Mono.just(
                ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body(body)
                        .build())).build();
    }
}
