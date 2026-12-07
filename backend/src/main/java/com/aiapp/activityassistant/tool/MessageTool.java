package com.aiapp.activityassistant.tool;

import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.service.MessageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * AI 工具调用（消息工具）：将提醒写入站内信（message 表），用户可在消息中心查看。
 * 后续可扩展为多渠道分发（飞书机器人 / 邮件 / 短信），站内信作为保底渠道。
 *
 * <p>参数由模型产出，缺字段或类型不符时以失败结果返回，交由调度器按重试策略处理；
 * 实际发送幂等由调度器按幂等键拦截，本工具自身不重复校验。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageTool implements Tool {

    private final MessageService messageService;

    /**
     * 返回工具名 {@code message}。
     *
     * @return 工具唯一标识
     */
    @Override
    public String name() {
        return "message";
    }

    /**
     * 向目标用户发送一条提醒类型的站内信。
     *
     * <p>缺少目标用户主键时直接返回失败，因为站内信必须指定接收人；
     * 标题统一加上「【提醒】」前缀便于在消息中心区分来源，正文原样保存。</p>
     *
     * @param params 需包含 targetUserId、title、content，activityId 可选
     * @return 成功时返回接收人与标题摘要
     */
    @Override
    public ToolResult execute(Map<String, Object> params) {
        Long targetUserId = toLong(params.get("targetUserId"));
        String targetUserName = String.valueOf(params.get("targetUserName"));
        String title = String.valueOf(params.get("title"));
        String content = String.valueOf(params.get("content"));
        Long activityId = toLong(params.get("activityId"));

        if (targetUserId == null) {
            return ToolResult.fail("目标用户 ID 缺失");
        }
        // 落站内信；标题前加【提醒】便于区分
        String fullTitle = "【提醒】" + title;
        messageService.send(targetUserId, fullTitle, content, activityId, MessageType.REMINDER);
        log.info("[消息工具] 已发送站内信 -> userId={}, title={}", targetUserId, title);
        return ToolResult.ok(Map.of(
                "sentTo", targetUserName,
                "title", title
        ));
    }

    /** 把模型产出的参数宽松转换为长整型，无法转换时返回 {@code null} */
    private static Long toLong(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try {
            return Long.valueOf(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
