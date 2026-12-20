package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.service.TaskService;
import org.springframework.stereotype.Component;

/**
 * 定时任务：任务截止前自动提醒。
 *
 * 每分钟扫描一次：未完成且距离截止不足 1 小时的任务，给负责人发送站内提醒。
 * 同一条任务只提醒一次（由 task_assignment.deadline_reminded 标记去重）。
 * 无登录态，因此不做权限校验。
 */
@Component
public class TaskDeadlineJob extends AbstractLockedJob {

    private final TaskService taskService;

    public TaskDeadlineJob(TaskService taskService, RedisService redisService) {
        super(redisService);
        this.taskService = taskService;
    }

    @Override
    protected String lockKey() {
        return "lock:scheduler:task-deadline";
    }

    @Override
    protected void doExecute() {
        taskService.remindUpcomingDeadlines();
    }
}
