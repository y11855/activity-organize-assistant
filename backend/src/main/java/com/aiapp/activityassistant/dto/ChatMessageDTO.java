package com.aiapp.activityassistant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 请求 DTO：发送聊天消息，支持文本、图片与语音三种类型。
 *
 * 文本消息必须提供 {@code content}；图片与语音消息通过先上传媒体文件拿到地址，
 * 再把 {@code mediaUrl} 带入本 DTO，{@code content} 可作为补充说明（可空）。
 */
@Data
@Schema(description = "发送聊天消息")
public class ChatMessageDTO {

    @Schema(description = "消息类型：text 文本、image 图片、voice 语音，缺省 text")
    private String type;

    @Schema(description = "文本内容；图片/语音消息可留空作补充说明")
    @Size(max = 500, message = "消息内容不能超过 500 字")
    private String content;

    @Schema(description = "图片或语音的访问地址（先调用聊天媒体上传接口获得）")
    @Size(max = 500, message = "媒体地址过长")
    private String mediaUrl;

    @Schema(description = "语音时长（秒），仅语音消息使用")
    @Min(value = 1, message = "语音时长至少 1 秒")
    @Max(value = 600, message = "语音时长不能超过 600 秒")
    private Integer duration;
}
