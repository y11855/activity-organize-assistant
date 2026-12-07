package com.aiapp.activityassistant.tool;

import java.util.Map;

/**
 * AI 工具调用：工具统一接口，每个工具实现幂等调用，避免重复操作（如重复发消息）。
 *
 * <p>实现类以 Spring Bean 形式注册，启动时由调度器按 {@link #name()} 建立索引，
 * 因此名称必须在全部实现之间唯一且稳定；执行参数是模型产出的通用键值对，
 * 实现内部需自行做类型转换与缺失校验。</p>
 */
public interface Tool {

    /**
     * 工具名称（唯一标识）。
     *
     * @return 调度器用于路由的工具名
     */
    String name();

    /**
     * 执行工具调用
     *
     * @param params 调用参数
     * @return 执行结果
     */
    ToolResult execute(Map<String, Object> params);
}
