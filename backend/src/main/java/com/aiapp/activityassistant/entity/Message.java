package com.aiapp.activityassistant.entity;

import com.aiapp.activityassistant.common.entity.BaseEntity;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * MyBatis-Plus 实体：站内消息（对应表 message）
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("message")
public class Message extends BaseEntity {

    /** 接收人 ID */
    private Long userId;

    /** 消息标题 */
    private String title;

    /** 消息类型编码，取值见 MessageType */
    private String msgType;

    /** 消息内容（纯文本，不使用 HTML 标签） */
    private String content;

    /** 关联活动 ID */
    private Long activityId;

    /** 0未读 1已读 */
    private Integer readStatus;
}
