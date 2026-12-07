package com.aiapp.activityassistant.common.enums;

/**
 * 站内消息类型：用于区分活动参与、讨论、任务等不同来源的通知。
 * 数据库 message.msg_type 保存 code，前端展示 label。
 *
 * <p>新增类型只需在此追加常量；历史数据出现未知编码时由 {@link #labelOf(String)} 兜底，
 * 不会因类型缺失导致消息列表渲染失败。</p>
 */
public enum MessageType {

    /** 活动创建后通知被勾选的参与成员 */
    ACTIVITY_JOINED("activity_joined", "活动参与"),

    /** 活动讨论区的新消息提醒 */
    DISCUSSION("discussion", "讨论消息"),

    /** 任务分配、任务即将截止等任务相关通知 */
    TASK_ASSIGNED("task_assigned", "任务通知"),

    /** 活动开始、报名截止等定时提醒 */
    REMINDER("reminder", "活动提醒"),

    /** 活动资料上传通知 */
    FILE_UPLOAD("file_upload", "资料更新"),

    /** 活动结束后的反馈邀请 */
    ACTIVITY_FEEDBACK("activity_feedback", "活动反馈"),

    /** 其他系统通知，作为未知类型的兜底 */
    SYSTEM("system", "系统通知");

    /** 存库编码：写入 message.msg_type */
    private final String code;
    /** 展示名称：接口返回给前端的文案 */
    private final String label;

    MessageType(String code, String label) {
        this.code = code;
        this.label = label;
    }

    /** 获取存库编码 */
    public String getCode() {
        return code;
    }

    /** 获取展示名称 */
    public String getLabel() {
        return label;
    }

    /**
     * 根据消息编码取展示名称，未知编码统一回退为「系统通知」。
     */
    public static String labelOf(String code) {
        for (MessageType type : values()) {
            if (type.code.equals(code)) {
                return type.label;
            }
        }
        return SYSTEM.label;
    }
}
