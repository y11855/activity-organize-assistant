package com.aiapp.activityassistant.entity;

import com.aiapp.activityassistant.common.entity.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * MyBatis-Plus 实体：聊天消息（对应表 chat_message）。
 *
 * 发送消息时先写入 Redis，由定时任务批量落库，本表是聊天记录的持久化副本；
 * createTime 使用发送时的原始时间，不依赖自动填充。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("chat_message")
public class ChatMessage extends BaseEntity {

    /** 所属活动 ID */
    private Long activityId;

    /** 发送人 ID */
    private Long senderId;

    /** 发送人昵称快照，避免用户改名后历史消息显示错乱 */
    private String senderName;

    /** 消息类型：text 文本、image 图片、voice 语音 */
    private String type;

    /** 文本内容；媒体消息可作为补充说明 */
    private String content;

    /** 图片或语音的访问地址，文本消息为空 */
    private String mediaUrl;

    /** 语音时长（秒），仅语音消息有值 */
    private Integer duration;
}
