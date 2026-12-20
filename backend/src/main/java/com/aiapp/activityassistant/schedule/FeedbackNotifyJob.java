package com.aiapp.activityassistant.schedule;

import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.QuestionnaireService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 定时任务：活动结束反馈通知。
 *
 * 每分钟扫描已到结束时间且未通知的「进行中」活动：
 * - 确保反馈问卷存在；
 * - 给所有报名参与者发站内消息引导填写反馈；
 * - 标记已通知并把活动置为「已完成」。
 */
@Slf4j
@Component
public class FeedbackNotifyJob extends AbstractLockedJob {

    private final ActivityService activityService;
    private final QuestionnaireService questionnaireService;
    private final QuestionnaireMapper questionnaireMapper;
    private final QuestionnaireResponseMapper responseMapper;
    private final MessageService messageService;

    public FeedbackNotifyJob(ActivityService activityService,
                             QuestionnaireService questionnaireService,
                             QuestionnaireMapper questionnaireMapper,
                             QuestionnaireResponseMapper responseMapper,
                             MessageService messageService,
                             RedisService redisService) {
        super(redisService);
        this.activityService = activityService;
        this.questionnaireService = questionnaireService;
        this.questionnaireMapper = questionnaireMapper;
        this.responseMapper = responseMapper;
        this.messageService = messageService;
    }

    @Override
    protected String lockKey() {
        return "lock:scheduler:feedback-notify";
    }

    /**
     * 扫描已到结束时间且未通知的进行中活动，逐个触发反馈通知。
     * 单个活动处理失败只记录日志并继续下一个，不影响整轮扫描。
     */
    @Override
    protected void doExecute() {
        LocalDateTime now = LocalDateTime.now();
        List<Activity> dueActivities = activityService.list(
                new LambdaQueryWrapper<Activity>()
                        .eq(Activity::getStatus, 2)
                        .lt(Activity::getEndTime, now)
                        .and(w -> w.isNull(Activity::getFeedbackNotified)
                                .or().eq(Activity::getFeedbackNotified, 0)));
        for (Activity activity : dueActivities) {
            try {
                notifyFeedback(activity);
            } catch (Exception e) {
                log.error("[结束通知] 活动 {} 处理失败", activity.getId(), e);
            }
        }
    }

    /**
     * 为单个活动补齐反馈问卷并向有效报名者发送填写邀请。
     *
     * 无报名问卷或无有效报名者时直接标记已通知并结束，避免同一活动被反复扫描；
     * 反馈问卷缺失时自动创建；站内消息逐条发送，单个用户失败不影响其他人。
     *
     * @param activity 待处理的活动
     */
    private void notifyFeedback(Activity activity) {
        Long activityId = activity.getId();
        // 1. 报名问卷（type=1）
        Questionnaire regQ = questionnaireMapper.selectOne(new LambdaQueryWrapper<Questionnaire>()
                .eq(Questionnaire::getActivityId, activityId)
                .and(w -> w.isNull(Questionnaire::getType).or().eq(Questionnaire::getType, 1))
                .last("LIMIT 1"));
        if (regQ == null) {
            log.info("[结束通知] 活动 {} 无报名问卷，跳过", activityId);
            markNotified(activity);
            return;
        }
        // 2. 报名参与者（排除已取消）
        List<QuestionnaireResponse> responses = responseMapper.selectList(
                new LambdaQueryWrapper<QuestionnaireResponse>()
                        .eq(QuestionnaireResponse::getQuestionnaireId, regQ.getId())
                        .ne(QuestionnaireResponse::getStatus, 2));
        if (responses.isEmpty()) {
            log.info("[结束通知] 活动 {} 无有效报名者，跳过", activityId);
            markNotified(activity);
            return;
        }
        // 3. 确保反馈问卷
        Long feedbackQId = questionnaireService.ensureFeedbackQuestionnaire(activityId);

        // 4. 通知内容（支持自定义模板，占位符 {activityName} {feedbackUrl}）
        String template = activity.getFeedbackTemplateContent();
        if (template == null || template.isBlank()) {
            template = "您参与的活动【{activityName}】已结束，诚邀您花 1 分钟填写反馈问卷，帮助我们持续改进：{feedbackUrl}";
        }
        String content = template
                .replace("{activityName}", activity.getTitle() == null ? "活动" : activity.getTitle())
                // 前端填写页路由是 /questionnaires/{id}/fill，链接带上 /fill 才能直接打开
                .replace("{feedbackUrl}", "/questionnaires/" + feedbackQId + "/fill");
        String title = "【活动反馈】" + (activity.getTitle() == null ? "活动已结束" : activity.getTitle());

        // 5. 逐个发消息（去重 respondentId）
        List<Long> respondentIds = responses.stream()
                .map(QuestionnaireResponse::getRespondentId)
                .filter(java.util.Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        for (Long userId : respondentIds) {
            try {
                messageService.send(userId, title, content, activityId, MessageType.ACTIVITY_FEEDBACK);
            } catch (Exception e) {
                log.error("[结束通知] 发送给用户 {} 失败", userId, e);
            }
        }
        log.info("[结束通知] 活动 {} 已通知 {} 名参与者", activityId, respondentIds.size());

        markNotified(activity);
    }

    /**
     * 标记活动已发送反馈通知，同时把活动状态推进为已完成。
     *
     * @param activity 已处理的活动
     */
    private void markNotified(Activity activity) {
        activity.setFeedbackNotified(1);
        activity.setStatus(3); // 已完成
        activityService.updateById(activity);
    }
}
