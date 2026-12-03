package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 响应 VO：站内消息的展示数据结构（仅暴露前端需要的字段）
 */
@Data
@Schema(description = "站内消息")
public class MessageVO {

    @Schema(description = "消息 ID")
    private Long id;

    @Schema(description = "接收人 ID")
    private Long userId;

    @Schema(description = "消息标题")
    private String title;

    @Schema(description = "消息类型编码")
    private String msgType;

    @Schema(description = "消息类型名称，前端直接展示")
    private String typeLabel;

    @Schema(description = "消息内容（纯文本）")
    private String content;

    @Schema(description = "关联活动 ID")
    private Long activityId;

    @Schema(description = "0未读 1已读")
    private Integer readStatus;

    @Schema(description = "创建时间")
    private LocalDateTime createTime;
}
