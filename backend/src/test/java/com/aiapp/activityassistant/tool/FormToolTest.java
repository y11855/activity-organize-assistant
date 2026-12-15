package com.aiapp.activityassistant.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：表单工具返回模拟表单标识与分享链接。
 */
class FormToolTest {

    @Test
    @DisplayName("工具名为 form，执行结果包含 formId 与 shareUrl")
    void returnsMockFormInfo() {
        FormTool tool = new FormTool();

        ToolResult result = tool.execute(Map.of("title", "报名表"));

        assertTrue(result.isSuccess());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) result.getData();
        assertEquals("form", tool.name());
        assertTrue(String.valueOf(data.get("formId")).startsWith("form_"));
        assertTrue(String.valueOf(data.get("shareUrl")).startsWith("https://example.com/form/"));
    }
}
