package com.aiapp.activityassistant.ai.provider;

import com.aiapp.activityassistant.ai.AiProvider;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * AI 能力（通义千问 Provider）：阿里通义千问适配（DashScope 文本生成 API）。
 * 文档：https://help.aliyun.com/zh/model-studio/developer-reference/use-qwen-by-calling-api
 *
 * <p>当前唯一可用的实现：采用同步阻塞调用并显式设置超时，超时或响应异常统一转为运行时异常，
 * 由上层 Agent 捕获后降级到规则兜底，避免模型不可用时阻塞整条业务流程。</p>
 */
@Slf4j
@Component
public class QwenProvider implements AiProvider {

    private static final String DASHSCOPE_URL =
            "https://dashscope.aliyuncs.com/api/v1/services/aigc/text-generation/generation";

    @Value("${activity-assistant.ai.qwen.api-key:}")
    private String apiKey;

    @Value("${activity-assistant.ai.qwen.model:qwen-plus}")
    private String model;

    @Value("${activity-assistant.ai.qwen.timeout:60000}")
    private long timeout;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final WebClient webClient = WebClient.builder()
            .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .build();

    /**
     * 单轮对话：以 system + user 两条消息请求 DashScope 并解析纯文本结果。
     *
     * <p>未配置密钥时直接抛出异常，属于部署配置问题而非临时故障；响应按固定结构解析，
     * 内容缺失或解析失败都带上原始响应便于排查。</p>
     *
     * @param systemPrompt 系统提示词
     * @param userPrompt 用户输入
     * @return 模型返回的文本内容
     * @throws IllegalStateException 未配置 API Key 时抛出
     */
    @Override
    public String chat(String systemPrompt, String userPrompt) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("未配置通义千问 API Key（环境变量 DASHSCOPE_API_KEY）");
        }

        Map<String, Object> body = Map.of(
                "model", model,
                "input", Map.of("messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userPrompt)
                )),
                "parameters", Map.of("result_format", "message")
        );

        String response = webClient.post()
                .uri(DASHSCOPE_URL)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                .block(Duration.ofMillis(timeout));

        try {
            // 按 DashScope 约定：正文位于 output.choices[0].message.content
            JsonNode root = objectMapper.readTree(response);
            JsonNode content = root.path("output").path("choices").get(0)
                    .path("message").path("content");
            if (content.isMissingNode() || content.asText().isBlank()) {
                throw new RuntimeException("通义千问返回内容为空: " + response);
            }
            return content.asText();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("解析通义千问响应失败: " + response, e);
        }
    }

    /**
     * 返回厂商标识 {@code qwen}。
     *
     * @return 工具名
     */
    @Override
    public String name() {
        return "qwen";
    }
}
