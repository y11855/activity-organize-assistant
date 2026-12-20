package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.dto.LogQuery;
import com.aiapp.activityassistant.entity.SysLog;
import com.aiapp.activityassistant.vo.LogBehaviorVO;
import com.aiapp.activityassistant.vo.LogOverviewVO;
import com.aiapp.activityassistant.vo.LogRecommendationVO;
import com.aiapp.activityassistant.vo.SysLogVO;

import java.util.List;

/**
 * 业务接口：系统日志的采集、查询与维护。
 *
 * 日志由切面异步写入，只服务于后台运维与行为分析，不参与业务主流程；
 * 概览、行为分析与相关推荐均直接走聚合 SQL，避免在应用层做全表扫描。
 */
public interface LogService {

    /**
     * 分页查询日志（按时间倒序）。
     */
    PageVO<SysLogVO> page(LogQuery query);

    /**
     * 概览统计：调用量、异常、慢请求、登录失败与在线用户。
     */
    LogOverviewVO overview();

    /**
     * 已产生日志的业务模块列表（筛选项）。
     */
    List<String> modules();

    /**
     * 行为分析：热门活动 Top10 与活跃时段分布。
     *
     * @param days 统计天数，会被收敛到 1 至 90 天之间
     */
    LogBehaviorVO behavior(int days);

    /**
     * 相关推荐：看过目标活动的用户还看过哪些活动。
     *
     * @param activityId 目标活动 ID
     */
    LogRecommendationVO recommend(Long activityId);

    /**
     * 清空全部日志。
     */
    void clear();

    /**
     * 批量写入日志。
     *
     * 由日志文件同步任务调用，一次提交多条，降低数据库往返次数。
     *
     * @param logs 待写入的日志列表
     * @return 实际写入条数
     */
    int saveAll(List<SysLog> logs);
}
