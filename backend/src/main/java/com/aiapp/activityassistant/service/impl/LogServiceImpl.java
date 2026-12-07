package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.LogQuery;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.SysLog;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.mapper.SysLogMapper;
import com.aiapp.activityassistant.service.LogService;
import com.aiapp.activityassistant.vo.LogBehaviorVO;
import com.aiapp.activityassistant.vo.LogOverviewVO;
import com.aiapp.activityassistant.vo.LogRecommendationVO;
import com.aiapp.activityassistant.vo.SysLogVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 业务实现：系统日志的写入、分页查询、概览统计、行为分析与清空。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LogServiceImpl extends ServiceImpl<SysLogMapper, SysLog> implements LogService {

    /** 行为分析允许的最大统计天数，避免一次扫描过多日志 */
    private static final int MAX_BEHAVIOR_DAYS = 90;
    /** 相关推荐使用的统计窗口（天） */
    private static final int RECOMMEND_DAYS = 30;

    private final ActivityMapper activityMapper;

    /**
     * 异步写入日志，异常在方法内吞掉。
     *
     * <p>由日志切面调用，必须保证主流程不被写日志的失败影响。</p>
     */
    @Override
    @Async
    public void saveAsync(SysLog sysLog) {
        try {
            save(sysLog);
        } catch (Exception e) {
            // 旁路逻辑：写日志失败只告警，绝不影响业务主流程
            log.warn("写入系统日志失败: {}", e.getMessage());
        }
    }

    /**
     * 分页查询日志，支持类型、模块、时间范围与关键词过滤。
     */
    @Override
    public PageVO<SysLogVO> page(LogQuery query) {
        // 条件按需拼接：logType/module 走等值，keyword 覆盖用户名、路径与操作名
        LambdaQueryWrapper<SysLog> wrapper = new LambdaQueryWrapper<SysLog>()
                .eq(StringUtils.hasText(query.getLogType()), SysLog::getLogType, query.getLogType())
                .eq(StringUtils.hasText(query.getModule()), SysLog::getModule, query.getModule())
                .ge(query.getStartTime() != null, SysLog::getCreateTime, query.getStartTime())
                .le(query.getEndTime() != null, SysLog::getCreateTime, query.getEndTime())
                .and(StringUtils.hasText(query.getKeyword()), w -> w
                        .like(SysLog::getUserName, query.getKeyword())
                        .or().like(SysLog::getRequestUri, query.getKeyword())
                        .or().like(SysLog::getOperation, query.getKeyword()))
                .orderByDesc(SysLog::getCreateTime)
                .orderByDesc(SysLog::getId);

        Page<SysLog> result = page(new Page<>(query.getPage(), query.getSize()), wrapper);
        List<SysLogVO> records = result.getRecords().stream().map(this::toVO).toList();
        return PageVO.of(records, result.getTotal(), result.getCurrent(), result.getSize());
    }

    /**
     * 概览统计，聚合逻辑全部下推到 SQL，无数据时返回空对象而非 null。
     */
    @Override
    public LogOverviewVO overview() {
        LogOverviewVO overview = baseMapper.selectOverview();
        return overview == null ? new LogOverviewVO() : overview;
    }

    /**
     * 查询已产生日志的业务模块，作为后台筛选项下拉。
     */
    @Override
    public List<String> modules() {
        return baseMapper.selectModules();
    }

    /**
     * 行为分析：热门活动 Top10 与 0-23 点活跃度分布。
     *
     * <p>统计天数收敛到 1 至 90 天；没有日志的小时补 0，保证前端折线图连续。</p>
     */
    @Override
    public LogBehaviorVO behavior(int days) {
        // 参数边界收敛：至少 1 天，最多 90 天
        int range = Math.max(1, Math.min(days, MAX_BEHAVIOR_DAYS));
        LogBehaviorVO vo = new LogBehaviorVO();
        vo.setDays(range);

        List<LogBehaviorVO.HotActivity> hotActivities = baseMapper.selectHotActivities(range);
        vo.setHotActivities(hotActivities == null ? List.of() : hotActivities);

        // 数据库只返回有日志的小时，这里补全 0-23 点，前端折线图不会出现断点
        Map<Integer, Integer> byHour = baseMapper.selectActiveHours(range).stream()
                .filter(item -> item.getHour() != null)
                .collect(Collectors.toMap(LogBehaviorVO.ActiveHour::getHour,
                        item -> item.getTotal() == null ? 0 : item.getTotal(), Integer::sum));
        vo.setActiveHours(IntStream.range(0, 24)
                .mapToObj(hour -> {
                    LogBehaviorVO.ActiveHour item = new LogBehaviorVO.ActiveHour();
                    item.setHour(hour);
                    item.setTotal(byHour.getOrDefault(hour, 0));
                    return item;
                })
                .toList());
        return vo;
    }

    /**
     * 相关推荐：统计近 30 天内同时浏览过目标活动的用户还看过哪些活动。
     *
     * @throws BusinessException 目标活动不存在时抛出
     */
    @Override
    public LogRecommendationVO recommend(Long activityId) {
        Activity activity = activityMapper.selectById(activityId);
        if (activity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "活动不存在");
        }
        LogRecommendationVO vo = new LogRecommendationVO();
        vo.setActivityId(activity.getId());
        vo.setActivityName(activity.getTitle());
        // 活动详情与报名问卷页在 SQL 中已统一归一为活动 ID，这里直接按活动 ID 查询
        List<LogRecommendationVO.RelatedActivity> items =
                baseMapper.selectRelatedActivities(activityId, RECOMMEND_DAYS);
        vo.setItems(items == null ? List.of() : items);
        return vo;
    }

    /**
     * 清空全部日志，用于后台一键清理。
     */
    @Override
    public void clear() {
        baseMapper.purgeAll();
    }

    /**
     * 实体转 VO：耗时降为 Integer，避免全局 Long→String 序列化影响前端排序展示。
     */
    private SysLogVO toVO(SysLog log) {
        SysLogVO vo = new SysLogVO();
        vo.setId(log.getId());
        vo.setLogType(log.getLogType());
        vo.setModule(log.getModule());
        vo.setOperation(log.getOperation());
        vo.setMethod(log.getMethod());
        vo.setRequestUri(log.getRequestUri());
        vo.setRequestParams(log.getRequestParams());
        vo.setResponseBody(log.getResponseBody());
        vo.setUserId(log.getUserId());
        vo.setUserName(log.getUserName());
        vo.setIp(log.getIp());
        vo.setClient(log.getClient());
        vo.setStatusCode(log.getStatusCode());
        vo.setDuration(log.getDuration() == null ? null : log.getDuration().intValue());
        vo.setSuccess(log.getSuccess());
        vo.setErrorMsg(log.getErrorMsg());
        vo.setCreateTime(log.getCreateTime());
        return vo;
    }
}
