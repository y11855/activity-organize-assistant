package com.aiapp.activityassistant.ai;

/**
 * AI 能力：AI 消息体（多轮对话的角色与内容）。
 *
 * <p>角色取值与主流大模型协议保持一致（system、user、assistant），
 * 通过静态工厂方法构造，避免手写角色字符串导致拼写错误。</p>
 *
 * @param role 消息角色
 * @param content 消息正文
 */
public record AiMessage(String role, String content) {

    /**
     * 构造系统消息，用于设定模型角色与输出约束。
     *
     * @param content 消息正文
     * @return 系统角色消息
     */
    public static AiMessage system(String content) {
        return new AiMessage("system", content);
    }

    /**
     * 构造用户消息。
     *
     * @param content 消息正文
     * @return 用户角色消息
     */
    public static AiMessage user(String content) {
        return new AiMessage("user", content);
    }

    /**
     * 构造助手消息，通常用于回填历史回复以保持上下文。
     *
     * @param content 消息正文
     * @return 助手角色消息
     */
    public static AiMessage assistant(String content) {
        return new AiMessage("assistant", content);
    }
}
