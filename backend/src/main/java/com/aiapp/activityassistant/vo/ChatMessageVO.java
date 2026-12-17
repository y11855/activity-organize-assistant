package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 响应 VO：聊天消息的展示数据结构（文本 / 图片 / 语音）。
 *
 * 消息发送时先写入 Redis 最近消息缓存，再由定时任务批量写入 chat_message 表；
 * 读取时优先取 Redis，缓存不足时回源数据库。图片与语音仅保存访问地址，
 * 媒体文件本身落盘在 {@code /api/uploads/chat-media} 下。
 */
@Data
@Schema(description = "聊天消息")
public class ChatMessageVO {

    @Schema(description = "消息 ID")
    private Long id;

    @Schema(description = "活动 ID")
    private Long activityId;

    @Schema(description = "发送人 ID")
    private Long senderId;

    @Schema(description = "发送人昵称")
    private String senderName;

    @Schema(description = "消息类型：text 文本、image 图片、voice 语音")
    private String type;

    @Schema(description = "文本内容；图片/语音消息可作为补充说明")
    private String content;

    @Schema(description = "图片或语音的访问地址，文本消息为空")
    private String mediaUrl;

    @Schema(description = "语音时长（秒），仅语音消息有值")
    private Integer duration;

    @Schema(description = "发送时间")
    private LocalDateTime createTime;
}
