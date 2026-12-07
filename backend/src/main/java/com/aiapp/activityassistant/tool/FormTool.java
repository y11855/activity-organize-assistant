package com.aiapp.activityassistant.tool;

import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * AI 工具调用（表单工具）：创建报名问卷/表单。
 *
 * <p>当前为占位实现，返回模拟的表单标识与分享链接，未真正创建问卷记录；
 * 后续接入自建问卷表后需在此完成题目落库并返回真实访问地址。</p>
 */
@Component
public class FormTool implements Tool {

    /**
     * 返回工具名 {@code form}。
     *
     * @return 工具唯一标识
     */
    @Override
    public String name() {
        return "form";
    }

    /**
     * 按参数创建报名表单（当前仅返回模拟结果）。
     *
     * @param params 需包含 title、questions、activityId
     * @return 包含模拟表单标识与分享链接的结果
     */
    @Override
    public ToolResult execute(Map<String, Object> params) {
        // TODO: 接入表单服务（如自建问卷表 + 生成分享链接）
        // params: title, questions[], activityId
        return ToolResult.ok(Map.of(
                "formId", "form_" + System.currentTimeMillis(),
                "shareUrl", "https://example.com/form/" + System.currentTimeMillis()
        ));
    }
}
