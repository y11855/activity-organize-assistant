package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.TaskAssignDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.mapper.TaskAssignmentMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.TaskService;
import com.aiapp.activityassistant.vo.MyTaskVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 业务实现：任务分工领域的具体逻辑（权限校验、派发、完成与缓存失效）。
 *
 * 任务的任何写操作都要失效活动详情缓存，否则详情页会继续展示旧的任务列表；
 * 完成动作额外上报事件，供大屏实时动态使用。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TaskServiceImpl extends ServiceImpl<TaskAssignmentMapper, TaskAssignment>
        implements TaskService {

    /** 任务截止时间在提醒文案中的格式 */
    private static final DateTimeFormatter DEADLINE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    /** 截止前提醒的提前量（小时） */
    private static final long REMIND_LEAD_HOURS = 1;
    /** 状态取值：待开始、进行中与逾期（已完成不在推导范围内） */
    private static final int STATUS_PENDING = 0;
    private static final int STATUS_IN_PROGRESS = 1;
    private static final int STATUS_OVERDUE = 3;

    /**
     * ActivityService 与本类存在构造器依赖环（ActivityService 详情聚合需要 TaskService），
     * 用字段注入 + @Lazy 打破：启动期只注入代理，首次调用时才解析真实 Bean。
     */
    @Lazy
    @Autowired
    private ActivityService activityService;

    private final ActivityEventPublisher eventPublisher;

    private final MessageService messageService;

    /**
     * 派发单个任务，初始状态为待开始（0）。
     *
     * 需要任务管理权限；落库后立即清除活动详情缓存。
     */
    @Override
    public Long assign(TaskAssignDTO dto) {
        activityService.checkManage(dto.getActivityId(), "task:manage");
        TaskAssignment task = new TaskAssignment();
        BeanUtils.copyProperties(dto, task);
        task.setStatus(0);
        save(task);
        // 任务属于活动详情的一部分，失效详情缓存
        activityService.evictDetailCache(dto.getActivityId());
        return task.getId();
    }

    /**
     * 批量派发任务，整体在一个事务内完成，避免部分成功导致任务数量与草稿不一致。
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void batchAssign(Long activityId, List<TaskAssignDTO> tasks) {
        activityService.checkManage(activityId, "task:manage");
        for (TaskAssignDTO dto : tasks) {
            dto.setActivityId(activityId);
            TaskAssignment task = new TaskAssignment();
            BeanUtils.copyProperties(dto, task);
            task.setStatus(0);
            save(task);
        }
        activityService.evictDetailCache(activityId);
    }

    /**
     * 标记任务完成（状态 2）。
     *
     * @throws BusinessException 任务不存在、非本人任务或无管理权限时抛出
     */
    @Override
    public void complete(Long id) {
        TaskAssignment task = getById(id);
        if (task == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 权限隔离：仅任务负责人本人可标记完成；未指定负责人时仅活动创建人
        Long currentUserId = UserContext.getCurrentUserId();
        if (task.getAssigneeId() != null) {
            if (!task.getAssigneeId().equals(currentUserId)) {
                throw new BusinessException(ResultCode.FORBIDDEN, "只能操作分配给自己的任务");
            }
        } else {
            activityService.checkOwnership(task.getActivityId());
        }
        task.setStatus(2);
        updateById(task);
        activityService.evictDetailCache(task.getActivityId());
        Activity activity = activityService.getById(task.getActivityId());
        if (activity != null) {
            eventPublisher.publish(ActivityEventType.TASK_COMPLETED, activity.getCreatorId(),
                    activity.getId(), "任务完成：" + task.getTitle());
        }
    }

    /**
     * 分页查询当前用户被分配的任务，按状态与截止时间升序排列。
     *
     * 逾期没有独立状态，筛选与展示都按「未完成 + 已过截止时间」动态换算：
     * 选「已逾期」时匹配未完成的过期任务，选「待开始/进行中」时排除这些任务，
     * 避免筛选结果与列表上的状态标签互相矛盾。
     *
     * 活动标题批量补齐，避免逐条查询活动表。
     */
    @Override
    public PageVO<MyTaskVO> listMine(Integer status, PageQuery query) {
        Long currentUserId = UserContext.getCurrentUserId();
        LocalDateTime now = LocalDateTime.now();
        LambdaQueryWrapper<TaskAssignment> wrapper = new LambdaQueryWrapper<TaskAssignment>()
                .eq(TaskAssignment::getAssigneeId, currentUserId)
                .orderByAsc(TaskAssignment::getStatus)
                .orderByAsc(TaskAssignment::getDeadline);
        if (status != null && status == STATUS_OVERDUE) {
            wrapper.in(TaskAssignment::getStatus, STATUS_PENDING, STATUS_IN_PROGRESS)
                    .lt(TaskAssignment::getDeadline, now);
        } else if (status != null && (status == STATUS_PENDING || status == STATUS_IN_PROGRESS)) {
            wrapper.eq(TaskAssignment::getStatus, status)
                    .and(w -> w.isNull(TaskAssignment::getDeadline)
                            .or().ge(TaskAssignment::getDeadline, now));
        } else if (status != null) {
            wrapper.eq(TaskAssignment::getStatus, status);
        }
        Page<TaskAssignment> page = page(new Page<>(query.getPage(), query.getSize()), wrapper);
        List<TaskAssignment> tasks = page.getRecords();
        if (tasks.isEmpty()) {
            return PageVO.of(new ArrayList<>(), page.getTotal(), page.getCurrent(), page.getSize());
        }
        // 批量补活动标题
        List<Long> activityIds = tasks.stream().map(TaskAssignment::getActivityId).distinct().toList();
        Map<Long, String> titleMap = activityService.listByIds(activityIds).stream()
                .collect(Collectors.toMap(Activity::getId, a -> a.getTitle() == null ? "" : a.getTitle()));
        List<MyTaskVO> records = tasks.stream().map(t -> {
            MyTaskVO vo = new MyTaskVO();
            BeanUtils.copyProperties(t, vo);
            vo.setActivityTitle(titleMap.getOrDefault(t.getActivityId(), ""));
            // 覆盖数据库中的原始状态，过期的未完成任务以「已逾期」展示
            vo.setStatus(resolveDisplayStatus(t));
            return vo;
        }).collect(Collectors.toList());
        return PageVO.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 查询活动下的全部任务，按截止时间升序，供详情页任务分工列表使用。
     */
    @Override
    public List<TaskAssignment> listByActivity(Long activityId) {
        return list(new LambdaQueryWrapper<TaskAssignment>()
                .eq(TaskAssignment::getActivityId, activityId)
                .orderByAsc(TaskAssignment::getDeadline));
    }

    /**
     * 推导任务的展示状态：未完成且已过截止时间的任务返回已逾期（3）。
     *
     * 已完成的任务即使过了截止时间也保持已完成；没有截止时间的任务不判逾期。
     */
    @Override
    public int resolveDisplayStatus(TaskAssignment task) {
        Integer status = task.getStatus();
        if (status == null) {
            return STATUS_PENDING;
        }
        boolean unfinished = status == STATUS_PENDING || status == STATUS_IN_PROGRESS;
        if (unfinished && task.getDeadline() != null && task.getDeadline().isBefore(LocalDateTime.now())) {
            return STATUS_OVERDUE;
        }
        return status;
    }

    /**
     * 扫描并提醒即将到期的任务，并为从未提醒过的已逾期任务补发一条逾期提醒。
     *
     * 即将到期的窗口固定为「现在 ~ 现在+1 小时」，必须含下界，否则已过期的任务
     * 会被当成即将截止反复播报；已过截止时间且从未提醒的任务单独走逾期文案并打标记，
     * 避免服务重启后它们一直留在扫描结果里。
     * 未指定负责人的任务直接打上提醒标记，避免每分钟被重复扫到；
     * 发送失败的不打标记，留给下一轮调度兜底重试。
     *
     * @return 本轮成功提醒的任务数
     */
    @Override
    public int remindUpcomingDeadlines() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime deadlineLine = now.plusHours(REMIND_LEAD_HOURS);
        // 未完成（待开始/进行中）且即将到期、尚未提醒过的任务
        List<TaskAssignment> upcoming = list(new LambdaQueryWrapper<TaskAssignment>()
                .in(TaskAssignment::getStatus, 0, 1)
                .isNotNull(TaskAssignment::getDeadline)
                .ge(TaskAssignment::getDeadline, now)
                .le(TaskAssignment::getDeadline, deadlineLine)
                .and(w -> w.isNull(TaskAssignment::getDeadlineReminded)
                        .or().eq(TaskAssignment::getDeadlineReminded, 0)));
        // 已过截止时间但从未提醒过的任务：补发逾期提醒，防止被下次扫描当作即将截止
        List<TaskAssignment> overdue = list(new LambdaQueryWrapper<TaskAssignment>()
                .in(TaskAssignment::getStatus, 0, 1)
                .isNotNull(TaskAssignment::getDeadline)
                .lt(TaskAssignment::getDeadline, now)
                .and(w -> w.isNull(TaskAssignment::getDeadlineReminded)
                        .or().eq(TaskAssignment::getDeadlineReminded, 0)));
        if (upcoming.isEmpty() && overdue.isEmpty()) {
            return 0;
        }
        // 批量补活动标题，用于拼接提醒文案
        List<Long> activityIds = Stream.concat(upcoming.stream(), overdue.stream())
                .map(TaskAssignment::getActivityId)
                .distinct()
                .toList();
        Map<Long, String> titleMap = activityService.listByIds(activityIds).stream()
                .collect(Collectors.toMap(Activity::getId, a -> a.getTitle() == null ? "" : a.getTitle()));
        int reminded = notifyTasks(upcoming, titleMap, false) + notifyTasks(overdue, titleMap, true);
        if (reminded > 0) {
            log.info("[任务提醒] 本轮提醒 {} 个任务", reminded);
        }
        return reminded;
    }

    /**
     * 逐条发送提醒并打上已提醒标记，返回本轮成功条数。
     *
     * @param tasks    待提醒任务
     * @param titleMap 活动 ID 到标题的映射
     * @param overdue  true 表示逾期补提醒，标题与正文使用「已逾期」口径
     */
    private int notifyTasks(List<TaskAssignment> tasks, Map<Long, String> titleMap, boolean overdue) {
        int reminded = 0;
        for (TaskAssignment task : tasks) {
            // 未指定负责人的任务无需提醒，直接标记避免反复扫描
            if (task.getAssigneeId() == null) {
                task.setDeadlineReminded(1);
                updateById(task);
                continue;
            }
            String deadline = task.getDeadline().format(DEADLINE_FORMAT);
            String activityTitle = titleMap.getOrDefault(task.getActivityId(), "");
            try {
                if (overdue) {
                    messageService.send(task.getAssigneeId(),
                            "任务已逾期：" + task.getTitle(),
                            "你在活动「" + activityTitle + "」中的任务「" + task.getTitle()
                                    + "」已于 " + deadline + " 截止，请尽快完成。",
                            task.getActivityId(), MessageType.TASK_ASSIGNED);
                } else {
                    messageService.send(task.getAssigneeId(),
                            "任务即将截止：" + task.getTitle(),
                            "你在活动「" + activityTitle + "」中的任务「" + task.getTitle()
                                    + "」将于 " + deadline + " 截止，请尽快完成。",
                            task.getActivityId(), MessageType.TASK_ASSIGNED);
                }
                task.setDeadlineReminded(1);
                updateById(task);
                reminded++;
            } catch (Exception e) {
                // 发送失败不标记，下一分钟调度会自动重试
                log.error("[任务提醒] 发送失败, taskId={}, assigneeId={}", task.getId(), task.getAssigneeId(), e);
            }
        }
        return reminded;
    }
}
