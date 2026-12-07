package com.aiapp.activityassistant.ai;

import com.aiapp.activityassistant.ai.provider.OpenAiProvider;
import com.aiapp.activityassistant.ai.provider.OllamaProvider;
import com.aiapp.activityassistant.ai.provider.QwenProvider;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * AI 能力（Provider 路由）：根据 application.yml 中 activity-assistant.ai.provider 动态选择实现
 *
 * <p>三种实现在启动时全部注入，切换厂商只需改配置而无需改动调用方；
 * 配置值大小写不敏感，取值非法时抛出业务异常而非静默降级，便于尽早暴露配置错误。</p>
 */
@Component
public class AiProviderRouter {

    private final OpenAiProvider openAiProvider;
    private final OllamaProvider ollamaProvider;
    private final QwenProvider qwenProvider;

    @Value("${activity-assistant.ai.provider:openai}")
    private String provider;

    /**
     * 注入全部厂商实现。
     *
     * @param openAiProvider OpenAI 兼容协议实现
     * @param ollamaProvider 本地 Ollama 实现
     * @param qwenProvider 通义千问实现
     */
    public AiProviderRouter(OpenAiProvider openAiProvider,
                            OllamaProvider ollamaProvider,
                            QwenProvider qwenProvider) {
        this.openAiProvider = openAiProvider;
        this.ollamaProvider = ollamaProvider;
        this.qwenProvider = qwenProvider;
    }

    /**
     * 按当前配置选出使用的大模型实现。
     *
     * @return 与配置匹配的实现
     * @throws BusinessException 配置值不在支持范围内时抛出
     */
    public AiProvider choose() {
        return switch (provider.toLowerCase()) {
            case "ollama" -> ollamaProvider;
            case "qwen" -> qwenProvider;
            case "openai" -> openAiProvider;
            default -> throw new BusinessException(ResultCode.AI_CALL_ERROR, "未知 AI provider: " + provider);
        };
    }
}
