package com.aiapp.activityassistant.common.mq;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 业务事件类型（Kafka 消息体中的 type 字段）。
 *
 * <p>描述文案直接用于大屏实时动态展示，因此保持中文短句；新增事件需同步消费者与大屏文案。</p>
 */
@Getter
@AllArgsConstructor
public enum ActivityEventType {

    /** 活动草稿创建完成 */
    ACTIVITY_CREATED("创建活动"),
    /** 活动正式发布，报名可见 */
    ACTIVITY_PUBLISHED("发布活动"),
    /** 活动被发起人取消 */
    ACTIVITY_CANCELLED("取消活动"),
    /** 参与者提交报名问卷 */
    REGISTRATION_SUBMITTED("新报名"),
    /** 任务分工中的任务被标记完成 */
    TASK_COMPLETED("任务完成"),
    /** 定时提醒发送成功 */
    REMINDER_SENT("提醒已发送");

    /** 事件描述：写入消息体并直接展示在大屏 */
    private final String description;
}
