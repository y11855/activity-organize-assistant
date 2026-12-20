package com.aiapp.activityassistant.schedule;

import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 定时任务触发器（Trigger）：只负责「什么时候做」，业务逻辑全部委托给对应的 Job。
 *
 * 对应 Quartz 中 Trigger 的角色。四个任务都按 1 分钟一次的固定频率扫描，
 * 具体的多实例互斥、异常隔离与耗时统计在 {@link AbstractLockedJob} 中实现。
 */
@Component
@RequiredArgsConstructor
public class SchedulerTrigger {

    private final ActivityDeadlineJob activityDeadlineJob;
    private final TaskDeadlineJob taskDeadlineJob;
    private final ReminderJob reminderJob;
    private final FeedbackNotifyJob feedbackNotifyJob;

    /** 活动截止：关闭已到期的报名问卷 */
    @Scheduled(cron = "0 * * * * ?")
    public void activityDeadline() {
        activityDeadlineJob.execute();
    }

    /** 任务截止：提醒即将到期的任务负责人 */
    @Scheduled(cron = "0 * * * * ?")
    public void taskDeadline() {
        taskDeadlineJob.execute();
    }

    /** 提醒调度：投递到达触发时间的站内提醒 */
    @Scheduled(cron = "0 * * * * ?")
    public void reminder() {
        reminderJob.execute();
    }

    /** 活动结束：通知参与者填写反馈问卷 */
    @Scheduled(cron = "0 * * * * ?")
    public void feedbackNotify() {
        feedbackNotifyJob.execute();
    }
}
