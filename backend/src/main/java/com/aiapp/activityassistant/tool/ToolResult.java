package com.aiapp.activityassistant.tool;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * AI 工具调用：工具执行结果封装（成功标记 / 数据 / 错误信息）。
 *
 * <p>调度器依据 {@code success} 判定是否需要重试，失败结果由工具实现给出可读的错误信息；
 * 通常通过 {@link #ok(Object)} 与 {@link #fail(String)} 构造，不直接使用全参构造。</p>
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ToolResult {

    private boolean success;

    /** 返回数据 */
    private Object data;

    /** 错误信息 */
    private String errorMessage;

    /**
     * 构造成功结果。
     *
     * @param data 工具产出的数据
     * @return 成功标记为真的结果
     */
    public static ToolResult ok(Object data) {
        return new ToolResult(true, data, null);
    }

    /**
     * 构造失败结果。
     *
     * @param errorMessage 失败原因，用于日志与重试判断
     * @return 成功标记为假的结果
     */
    public static ToolResult fail(String errorMessage) {
        return new ToolResult(false, null, errorMessage);
    }
}
