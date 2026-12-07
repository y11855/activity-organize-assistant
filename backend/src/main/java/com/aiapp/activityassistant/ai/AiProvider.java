package com.aiapp.activityassistant.ai;

import java.util.List;

/**
 * AI 能力：大模型统一接口，屏蔽不同厂商实现的差异。
 *
 * <p>默认方法提供了降级实现：未重写 {@code streamChat} 的厂商直接退化为同步对话，
 * 不支持多轮消息的实现抛出异常，因此上层调用多轮接口前需确认目标厂商已覆盖。</p>
 */
public interface AiProvider {

    /**
     * 单轮对话调用。
     *
     * @param systemPrompt 系统提示词，约束模型角色与输出格式
     * @param userPrompt 用户输入
     * @return 模型返回的文本内容
     */
    String chat(String systemPrompt, String userPrompt);

    /**
     * 流式对话（默认退化为单轮同步对话）。
     *
     * @param systemPrompt 系统提示词
     * @param userPrompt 用户输入
     * @return 模型返回的完整文本
     */
    default String streamChat(String systemPrompt, String userPrompt) {
        return chat(systemPrompt, userPrompt);
    }

    /**
     * 多轮对话。
     *
     * <p>默认实现直接抛出异常，未适配多轮消息的厂商会被上层捕获后回退到单轮调用。</p>
     *
     * @param messages 按时间顺序排列的多轮消息
     * @return 模型返回的文本内容
     */
    default String chat(List<AiMessage> messages) {
        throw new UnsupportedOperationException();
    }

    /**
     * 返回厂商标识。
     *
     * @return 与配置项取值一致的 provider 名称
     */
    String name();
}
