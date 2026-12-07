package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.ActivityEventLogSaveDTO;
import com.aiapp.activityassistant.entity.ActivityEventLog;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ActivityEventLogMapper;
import com.aiapp.activityassistant.service.ActivityEventLogService;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ActivityEventLogVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 业务实现：活动事件日志领域的具体逻辑（权限校验、记录增删与 VO 组装）。
 */
@Service
@RequiredArgsConstructor
public class ActivityEventLogServiceImpl implements ActivityEventLogService {

    private final ActivityEventLogMapper eventLogMapper;
    private final ActivityService activityService;
    private final UserService userService;

    /**
     * 记录一条活动事件。
     *
     * <p>需要活动管理权限；未传入发生时间时按服务器当前时间补齐，记录人取登录上下文。</p>
     */
    @Override
    public Long add(Long activityId, ActivityEventLogSaveDTO dto) {
        activityService.checkManage(activityId, "activity:manage");
        ActivityEventLog log = new ActivityEventLog();
        BeanUtils.copyProperties(dto, log);
        log.setActivityId(activityId);
        log.setRecorderId(UserContext.getCurrentUserId());
        if (dto.getOccurredAt() == null) {
            log.setOccurredAt(LocalDateTime.now());
        }
        eventLogMapper.insert(log);
        return log.getId();
    }

    /**
     * 查询活动事件列表：参与成员可查看，按发生时间倒序，可按事件类型过滤。
     */
    @Override
    public List<ActivityEventLogVO> listByActivity(Long activityId, Integer eventType) {
        // 事件记录属于活动详情的一部分，参与成员可查看
        activityService.checkAccess(activityId);
        LambdaQueryWrapper<ActivityEventLog> qw = new LambdaQueryWrapper<ActivityEventLog>()
                .eq(ActivityEventLog::getActivityId, activityId)
                .orderByDesc(ActivityEventLog::getOccurredAt);
        if (eventType != null) {
            qw.eq(ActivityEventLog::getEventType, eventType);
        }
        List<ActivityEventLog> list = eventLogMapper.selectList(qw);
        if (list.isEmpty()) {
            return new ArrayList<>();
        }
        // 批量查记录人姓名，避免 N+1
        Set<Long> recorderIds = list.stream()
                .map(ActivityEventLog::getRecorderId)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> nameMap = recorderIds.isEmpty() ? Map.of()
                : userService.listByIds(recorderIds).stream()
                        .collect(Collectors.toMap(User::getId, u -> u.getNickname() == null ? "" : u.getNickname()));
        return list.stream().map(log -> {
            ActivityEventLogVO vo = new ActivityEventLogVO();
            BeanUtils.copyProperties(log, vo);
            vo.setRecorderName(nameMap.getOrDefault(log.getRecorderId(), ""));
            return vo;
        }).collect(Collectors.toList());
    }

    /**
     * 删除一条活动事件。
     *
     * <p>同时校验权限与归属，防止通过伪造活动 ID 删除其他活动的事件。</p>
     */
    @Override
    public void delete(Long activityId, Long id) {
        activityService.checkManage(activityId, "activity:manage");
        ActivityEventLog log = eventLogMapper.selectById(id);
        if (log == null || !log.getActivityId().equals(activityId)) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        eventLogMapper.deleteById(id);
    }
}
