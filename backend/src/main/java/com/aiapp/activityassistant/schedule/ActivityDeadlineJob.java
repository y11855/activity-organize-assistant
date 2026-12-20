package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.service.QuestionnaireService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 定时任务：活动截止后自动关闭报名问卷。
 *
 * 每分钟扫描一次：活动结束时间已到的报名问卷（type=1）自动置为已截止，
 * 禁止参与者继续报名。与提交接口的活动截止时间校验形成双保险。
 * 多实例互斥与异常处理由 {@link AbstractLockedJob} 统一负责。
 */
@Slf4j
@Component
public class ActivityDeadlineJob extends AbstractLockedJob {

    private final QuestionnaireService questionnaireService;

    public ActivityDeadlineJob(QuestionnaireService questionnaireService, RedisService redisService) {
        super(redisService);
        this.questionnaireService = questionnaireService;
    }

    @Override
    protected String lockKey() {
        return "lock:scheduler:activity-deadline";
    }

    /**
     * 扫描活动已结束但仍开放的报名问卷并自动截止，仅有实际关闭记录时才打印日志，减少空跑噪音。
     */
    @Override
    protected void doExecute() {
        int closed = questionnaireService.closeExpiredQuestionnaires();
        if (closed > 0) {
            log.info("[截止调度] 自动关闭已截止报名问卷 {} 个", closed);
        }
    }
}
