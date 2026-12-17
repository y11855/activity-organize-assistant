package com.aiapp.activityassistant.tool;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单元测试：日历占位工具的标识与模拟创建结果。
 */
class CalendarToolTest {

    @Test
    @DisplayName("工具标识为 calendar")
    void nameIsCalendar() {
        assertEquals("calendar", new CalendarTool().name());
    }

    @Test
    @DisplayName("执行占位实现返回带事件 ID 和创建状态的成功结果")
    @SuppressWarnings("unchecked")
    void executeReturnsMockCalendarEvent() {
        ToolResult result = new CalendarTool().execute(Map.of(
                "title", "元旦晚会", "startTime", "2026-12-31T18:00"));

        assertTrue(result.isSuccess());
        Map<String, Object> data = (Map<String, Object>) result.getData();
        assertEquals("created", data.get("status"));
        assertTrue(String.valueOf(data.get("eventId")).startsWith("calendar_"));
    }
}
