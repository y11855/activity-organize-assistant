package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.service.ReminderService;
import org.springframework.stereotype.Component;

/**
 * 定时任务：提醒任务调度。
 *
 * 每分钟扫描一次到期提醒并投递通知；多实例互斥与异常隔离由基类统一处理。
 */
@Component
public class ReminderJob extends AbstractLockedJob {

    private final ReminderService reminderService;

    public ReminderJob(ReminderService reminderService, RedisService redisService) {
        super(redisService);
        this.reminderService = reminderService;
    }

    @Override
    protected String lockKey() {
        return "lock:scheduler:reminder";
    }

    @Override
    protected void doExecute() {
        reminderService.triggerDueReminders();
    }
}
