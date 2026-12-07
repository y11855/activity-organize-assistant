package com.aiapp.activityassistant.tool;

import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * AI 工具调用（日历工具）：将活动写入日历。
 *
 * <p>当前为占位实现，仅回显生成的日程标识，尚未接入真实日历服务；
 * 因此不会产生外部副作用，重复调用也不会在日历上留下脏数据。</p>
 */
@Component
public class CalendarTool implements Tool {

    /**
     * 返回工具名 {@code calendar}。
     *
     * @return 工具唯一标识
     */
    @Override
    public String name() {
        return "calendar";
    }

    /**
     * 按参数创建日程（当前仅返回模拟结果）。
     *
     * @param params 需包含 title、startTime、endTime、location、attendees
     * @return 包含模拟日程标识与状态的结果
     */
    @Override
    public ToolResult execute(Map<String, Object> params) {
        // TODO: 接入日历 API（如飞书/企业微信日历）
        // params: title, startTime, endTime, location, attendees
        return ToolResult.ok(Map.of(
                "eventId", "calendar_" + System.currentTimeMillis(),
                "status", "created"
        ));
    }
}
