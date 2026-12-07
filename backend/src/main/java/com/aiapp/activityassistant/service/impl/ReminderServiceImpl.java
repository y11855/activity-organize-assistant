package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.IdempotentKeyGenerator;
import com.aiapp.activityassistant.dto.ReminderCreateDTO;
import com.aiapp.activityassistant.dto.ReminderUpdateDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Reminder;
import com.aiapp.activityassistant.mapper.ReminderMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.ReminderService;
import com.aiapp.activityassistant.tool.ToolDispatcher;
import com.aiapp.activityassistant.vo.ReminderVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 业务实现：定时提醒领域的具体逻辑（幂等创建、到期触发、失败重试与事件发布）。
 *
 * <p>状态取值为：0 待触发、1 已发送、2 已取消、3 发送失败。调度器每轮处理「已到期待触发」
 * 与「发送失败但未达重试上限」两类记录，达到上限后不再被捞起，避免无限重试。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReminderServiceImpl extends ServiceImpl<ReminderMapper, Reminder>
        implements ReminderService {

    private final ActivityService activityService;
    private final ToolDispatcher toolDispatcher;
    private final IdempotentKeyGenerator idempotentKeyGenerator;
    private final ActivityEventPublisher eventPublisher;

    /** 提醒失败后的最大重试次数（每次调度最多再尝试 1 次，配合 ToolDispatcher 内部同步重试） */
    private static final int MAX_RETRY = 3;

    /**
     * 创建提醒，初始状态为待触发。
     *
     * <p>活动成员即可创建，未指定目标用户时默认发给自己；
     * 幂等键由「活动 + 目标用户 + 触发时间 + 标题」生成，重复提交不会产生多条提醒。</p>
     */
    @Override
    public Long create(ReminderCreateDTO dto) {
        // 活动成员即可创建提醒（不限制只有负责人）；默认目标为自己
        activityService.checkAccess(dto.getActivityId());
        Reminder reminder = new Reminder();
        BeanUtils.copyProperties(dto, reminder);
        if (reminder.getTargetUserId() == null) {
            reminder.setTargetUserId(UserContext.getCurrentUserId());
        }
        reminder.setStatus(0);
        reminder.setRetryCount(0);
        // 幂等键：活动 + 目标用户 + 触发时间 + 标题
        reminder.setIdempotentKey(idempotentKeyGenerator.generate(
                "reminder", String.valueOf(dto.getActivityId()),
                String.valueOf(reminder.getTargetUserId()),
                String.valueOf(dto.getTriggerTime()),
                dto.getTitle()
        ));
        save(reminder);
        return reminder.getId();
    }

    /**
     * 取消提醒：活动负责人可取消任意提醒，目标用户可取消发给自己的提醒。
     *
     * @throws BusinessException 提醒不存在、已取消或已非待触发状态时抛出
     */
    @Override
    public void cancel(Long id) {
        Reminder reminder = getById(id);
        if (reminder == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 权限：活动负责人可取消，或提醒的目标用户可取消发给自己的提醒
        boolean isTarget = reminder.getTargetUserId() != null
                && reminder.getTargetUserId().equals(UserContext.getCurrentUserId());
        if (!isTarget) {
            activityService.checkManage(reminder.getActivityId(), "reminder:manage");
        }
        // 状态：0待触发 1已发送 2已取消 3发送失败；只有「待触发」才允许取消
        Integer status = reminder.getStatus();
        if (status != null && status == 2) {
            throw new BusinessException(ResultCode.REMINDER_ALREADY_CANCELLED);
        }
        if (status == null || status != 0) {
            throw new BusinessException(ResultCode.REMINDER_NOT_CANCELLABLE);
        }
        reminder.setStatus(2);
        updateById(reminder);
        log.info("[提醒] 已取消提醒, id={}", id);
    }

    /**
     * 更新提醒的标题、内容或触发时间，仅待触发状态可改。
     *
     * <p>任一字段变更后重新生成幂等键，否则新时间与旧键不匹配会影响去重。</p>
     *
     * @throws BusinessException 提醒不存在或状态不允许修改时抛出
     */
    @Override
    public void update(Long id, ReminderUpdateDTO dto) {
        Reminder reminder = getById(id);
        if (reminder == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 权限：活动负责人可修改，或提醒的目标用户可修改发给自己的提醒
        boolean isTarget = reminder.getTargetUserId() != null
                && reminder.getTargetUserId().equals(UserContext.getCurrentUserId());
        if (!isTarget) {
            activityService.checkManage(reminder.getActivityId(), "reminder:manage");
        }
        // 状态：只有「待触发」才允许修改（已发送/已取消/失败的不可改）
        Integer status = reminder.getStatus();
        if (status == null || status != 0) {
            throw new BusinessException(ResultCode.REMINDER_NOT_CANCELLABLE, "仅待触发的提醒可以修改");
        }
        boolean changed = false;
        if (dto.getTitle() != null) {
            reminder.setTitle(dto.getTitle());
            changed = true;
        }
        if (dto.getContent() != null) {
            reminder.setContent(dto.getContent());
            changed = true;
        }
        if (dto.getTriggerTime() != null) {
            reminder.setTriggerTime(dto.getTriggerTime());
            changed = true;
        }
        if (!changed) {
            return;
        }
        // 触发时间或标题变更后重新生成幂等键，避免与其他提醒冲突
        reminder.setIdempotentKey(idempotentKeyGenerator.generate(
                "reminder", String.valueOf(reminder.getActivityId()),
                String.valueOf(reminder.getTargetUserId()),
                String.valueOf(reminder.getTriggerTime()),
                reminder.getTitle()));
        updateById(reminder);
        log.info("[提醒] 已更新提醒, id={}", id);
    }

    /**
     * 查询活动下的提醒列表，参与成员即可查看，按触发时间升序。
     */
    @Override
    public List<ReminderVO> listByActivity(Long activityId) {
        activityService.checkAccess(activityId);
        List<Reminder> list = list(new LambdaQueryWrapper<Reminder>()
                .eq(Reminder::getActivityId, activityId)
                .orderByAsc(Reminder::getTriggerTime));
        return list.stream().map(r -> {
            ReminderVO vo = new ReminderVO();
            BeanUtils.copyProperties(r, vo);
            return vo;
        }).collect(Collectors.toList());
    }

    /**
     * 扫描并触发到期提醒，由调度器周期性调用。
     *
     * <p>通过工具调度器统一发送站内信（内部保证幂等与同步重试）；
     * 发送成功置为已发送并上报事件，失败则累加重试次数并置为发送失败。</p>
     */
    @Override
    public void triggerDueReminders() {
        // 两类提醒需要处理：
        // 1. 待触发且已到时间（status=0 AND trigger_time <= now）
        // 2. 发送失败且未超过最大重试次数（status=3 AND retry_count < MAX_RETRY）
        List<Reminder> dueList = list(new LambdaQueryWrapper<Reminder>()
                .and(w -> w.eq(Reminder::getStatus, 0)
                        .le(Reminder::getTriggerTime, LocalDateTime.now()))
                .or(w -> w.eq(Reminder::getStatus, 3)
                        .lt(Reminder::getRetryCount, MAX_RETRY)));

        for (Reminder reminder : dueList) {
            try {
                // 通过消息工具发送（落站内信），工具调度器保证幂等 + 同步重试
                toolDispatcher.dispatch(reminder.getActivityId(), "message", Map.of(
                        "targetUserId", reminder.getTargetUserId(),
                        "targetUserName", reminder.getTargetUserName() == null ? "" : reminder.getTargetUserName(),
                        "title", reminder.getTitle(),
                        "content", reminder.getContent() == null ? "" : reminder.getContent(),
                        "activityId", reminder.getActivityId()
                ));
                reminder.setStatus(1);
                reminder.setRetryCount(0);
                Activity activity = activityService.getById(reminder.getActivityId());
                if (activity != null) {
                    eventPublisher.publish(ActivityEventType.REMINDER_SENT, activity.getCreatorId(),
                            activity.getId(), "提醒已发送：" + reminder.getTitle());
                }
            } catch (Exception e) {
                log.error("[提醒] 发送失败, reminderId={}, retryCount={}", reminder.getId(), reminder.getRetryCount(), e);
                reminder.setRetryCount(reminder.getRetryCount() + 1);
                // status 保持为失败；retry_count < MAX 时下一轮调度会自动重试，达到上限后不再被捞起
                reminder.setStatus(3);
            }
            updateById(reminder);
        }
        if (!dueList.isEmpty()) {
            log.info("[提醒] 本轮处理 {} 条提醒", dueList.size());
        }
    }

    /**
     * 查询发给当前用户的提醒列表，按触发时间倒序，最近的在前。
     */
    @Override
    public List<ReminderVO> listMine() {
        Long userId = UserContext.getCurrentUserId();
        List<Reminder> list = list(new LambdaQueryWrapper<Reminder>()
                .eq(Reminder::getTargetUserId, userId)
                .orderByDesc(Reminder::getTriggerTime));
        return list.stream().map(r -> {
            ReminderVO vo = new ReminderVO();
            BeanUtils.copyProperties(r, vo);
            return vo;
        }).collect(Collectors.toList());
    }
}
