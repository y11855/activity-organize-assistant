package com.aiapp.activityassistant.ai.provider;

import com.aiapp.activityassistant.ai.AiProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * AI 能力（OpenAI Provider）：OpenAI 适配。
 *
 * <p>通过配置项指定接入地址、密钥与模型名，地址可指向任意兼容 OpenAI 协议的网关；
 * 当前调用尚未实现，选择该厂商时会在调用处直接抛出异常，上层需具备降级处理。</p>
 */
@Component
public class OpenAiProvider implements AiProvider {

    @Value("${activity-assistant.ai.openai.base-url:https://api.openai.com/v1}")
    private String baseUrl;

    @Value("${activity-assistant.ai.openai.api-key:}")
    private String apiKey;

    @Value("${activity-assistant.ai.openai.model:gpt-4o-mini}")
    private String model;

    private final WebClient webClient = WebClient.create();

    /**
     * 单轮对话（尚未实现，暂直接抛出异常）。
     *
     * @param systemPrompt 系统提示词
     * @param userPrompt 用户输入
     * @return 模型返回的文本内容
     */
    @Override
    public String chat(String systemPrompt, String userPrompt) {
        // TODO: 调用 OpenAI Chat Completions API
        throw new UnsupportedOperationException("待实现 OpenAI 调用");
    }

    /**
     * 返回厂商标识 {@code openai}。
     *
     * @return 工具名
     */
    @Override
    public String name() {
        return "openai";
    }
}
