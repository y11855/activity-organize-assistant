package com.aiapp.activityassistant.ai.provider;

import com.aiapp.activityassistant.ai.AiProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * AI 能力（Ollama Provider）：本地 Ollama 适配。
 *
 * <p>面向本地部署的模型服务，无需 API Key，仅依赖 Base 地址与模型名；
 * 当前调用尚未实现，选择该厂商时会在调用处直接抛出异常。</p>
 */
@Component
public class OllamaProvider implements AiProvider {

    @Value("${activity-assistant.ai.ollama.base-url:http://localhost:11434}")
    private String baseUrl;

    @Value("${activity-assistant.ai.ollama.model:qwen2.5:7b}")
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
        // TODO: POST {baseUrl}/api/chat
        // body: { model, stream: false, messages: [...] }
        throw new UnsupportedOperationException("待实现 Ollama 调用");
    }

    /**
     * 返回厂商标识 {@code ollama}。
     *
     * @return 工具名
     */
    @Override
    public String name() {
        return "ollama";
    }
}
