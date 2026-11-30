package com.aiapp.activityassistant.mapper;

import com.aiapp.activityassistant.entity.SysLog;
import com.aiapp.activityassistant.vo.LogBehaviorVO;
import com.aiapp.activityassistant.vo.LogOverviewVO;
import com.aiapp.activityassistant.vo.LogRecommendationVO;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * MyBatis-Plus Mapper：系统日志表（sys_log）的数据访问接口。
 *
 * <p>概览统计用一条聚合 SQL 完成，避免多次往返数据库；清空操作为物理删除，
 * 防止日志数据越积越多。</p>
 */
@Mapper
public interface SysLogMapper extends BaseMapper<SysLog> {

    /**
     * 概览统计：一次查询返回六项核心指标。
     *
     * <p>在线用户以「近 30 分钟产生过日志的去重用户数」近似，无需额外维护在线状态。</p>
     */
    @Select("""
            SELECT
                COUNT(*) AS total_calls,
                COUNT(CASE WHEN create_time >= CURDATE() THEN 1 END) AS today_calls,
                COUNT(CASE WHEN log_type = 'exception' THEN 1 END) AS exception_count,
                COUNT(CASE WHEN duration >= 1000 THEN 1 END) AS slow_count,
                COUNT(CASE WHEN log_type = 'login' AND success = 0 THEN 1 END) AS login_fail_count,
                (SELECT COUNT(DISTINCT user_id) FROM sys_log
                  WHERE deleted = 0 AND user_id IS NOT NULL
                    AND create_time >= DATE_SUB(NOW(), INTERVAL 30 MINUTE)) AS online_users
            FROM sys_log
            WHERE deleted = 0
            """)
    LogOverviewVO selectOverview();

    /** 已产生日志的业务模块（筛选项） */
    @Select("SELECT DISTINCT module FROM sys_log WHERE deleted = 0 AND module IS NOT NULL ORDER BY module")
    List<String> selectModules();

    /**
     * 热门活动 Top10：统计活动详情接口（GET /activities/{id}）的访问次数。
     *
     * <p>路径中的活动 ID 通过 SUBSTRING_INDEX 提取，再关联 activity 表取标题；
     * 时间范围由服务层限制在 1-90 天内，避免全表扫描。</p>
     */
    @Select("""
            SELECT CAST(SUBSTRING_INDEX(l.request_uri, '/', -1) AS UNSIGNED) AS activity_id,
                   a.title AS activity_name,
                   COUNT(*) AS visit_count
            FROM sys_log l
            JOIN activity a
              ON a.id = CAST(SUBSTRING_INDEX(l.request_uri, '/', -1) AS UNSIGNED)
             AND a.deleted = 0
            WHERE l.deleted = 0
              AND l.method = 'GET'
              AND l.request_uri REGEXP '^/activities/[0-9]+$'
              AND l.create_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)
            GROUP BY activity_id, a.title
            ORDER BY visit_count DESC
            LIMIT 10
            """)
    List<LogBehaviorVO.HotActivity> selectHotActivities(@Param("days") int days);

    /** 活跃时段分布：按日志产生的小时聚合，缺失小时由服务层补 0 */
    @Select("""
            SELECT HOUR(create_time) AS hour,
                   COUNT(*) AS total
            FROM sys_log
            WHERE deleted = 0
              AND create_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)
            GROUP BY HOUR(create_time)
            ORDER BY hour
            """)
    List<LogBehaviorVO.ActiveHour> selectActiveHours(@Param("days") int days);

    /**
     * 相关推荐：访问过目标活动的用户，还共同访问过哪些活动。
     *
     * <p>先取目标活动的去重用户集合，再按用户关联其他活动详情访问记录，
     * 用 COUNT(DISTINCT user_id) 作为共同访问人数，天然去重、避免刷量。</p>
     */
    @Select("""
            SELECT CAST(SUBSTRING_INDEX(o.request_uri, '/', -1) AS UNSIGNED) AS activity_id,
                   a.title AS activity_name,
                   COUNT(DISTINCT o.user_id) AS co_view_count
            FROM (SELECT DISTINCT user_id
                  FROM sys_log
                  WHERE deleted = 0
                    AND user_id IS NOT NULL
                    AND request_uri = #{uri}
                    AND create_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)) v
            JOIN sys_log o
              ON o.user_id = v.user_id
             AND o.deleted = 0
            JOIN activity a
              ON a.id = CAST(SUBSTRING_INDEX(o.request_uri, '/', -1) AS UNSIGNED)
             AND a.deleted = 0
            WHERE o.request_uri REGEXP '^/activities/[0-9]+$'
              AND o.request_uri <> #{uri}
              AND o.create_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)
            GROUP BY activity_id, a.title
            ORDER BY co_view_count DESC
            LIMIT 10
            """)
    List<LogRecommendationVO.RelatedActivity> selectRelatedActivities(
            @Param("uri") String uri, @Param("days") int days);

    /** 清空全部日志（物理删除，含已逻辑删除的数据） */
    @Delete("DELETE FROM sys_log")
    int purgeAll();
}
