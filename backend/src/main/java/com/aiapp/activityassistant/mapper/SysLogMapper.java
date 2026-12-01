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
     * 热门活动 Top10：统计活动详情的访问次数。
     *
     * <p>用户查看活动有两个入口，必须合并统计，否则从报名问卷进入的活动不会出现在榜单：
     * 1. 活动详情页 /activities/{id}
     * 2. 报名问卷页 /questionnaires/{id}，通过 questionnaire.activity_id 归到所属活动</p>
     *
     * <p>时间范围由服务层限制在 1-90 天内，避免全表扫描。</p>
     */
    @Select("""
            WITH activity_views AS (
                SELECT CAST(SUBSTRING_INDEX(request_uri, '/', -1) AS UNSIGNED) AS activity_id
                FROM sys_log
                WHERE deleted = 0
                  AND method = 'GET'
                  AND request_uri REGEXP '^/activities/[0-9]+$'
                  AND create_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)
                UNION ALL
                SELECT q.activity_id
                FROM sys_log l
                JOIN questionnaire q
                  ON q.id = CAST(SUBSTRING_INDEX(l.request_uri, '/', -1) AS UNSIGNED)
                 AND q.deleted = 0
                WHERE l.deleted = 0
                  AND l.method = 'GET'
                  AND l.request_uri REGEXP '^/questionnaires/[0-9]+$'
                  AND l.create_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)
            )
            SELECT v.activity_id AS activity_id,
                   a.title AS activity_name,
                   COUNT(*) AS visit_count
            FROM activity_views v
            JOIN activity a
              ON a.id = v.activity_id
             AND a.deleted = 0
            GROUP BY v.activity_id, a.title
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
     * <p>先把“活动详情页 + 报名问卷页”统一归一为 (activity_id, user_id) 访问记录，
     * 再按用户找共同访问的其他活动；用 COUNT(DISTINCT user_id) 作为共同访问人数，
     * 天然去重、避免同一用户多次刷新抬高权重。</p>
     */
    @Select("""
            WITH activity_views AS (
                SELECT CAST(SUBSTRING_INDEX(request_uri, '/', -1) AS UNSIGNED) AS activity_id,
                       user_id
                FROM sys_log
                WHERE deleted = 0
                  AND user_id IS NOT NULL
                  AND request_uri REGEXP '^/activities/[0-9]+$'
                  AND create_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)
                UNION ALL
                SELECT q.activity_id,
                       l.user_id
                FROM sys_log l
                JOIN questionnaire q
                  ON q.id = CAST(SUBSTRING_INDEX(l.request_uri, '/', -1) AS UNSIGNED)
                 AND q.deleted = 0
                WHERE l.deleted = 0
                  AND l.user_id IS NOT NULL
                  AND l.request_uri REGEXP '^/questionnaires/[0-9]+$'
                  AND l.create_time >= DATE_SUB(NOW(), INTERVAL #{days} DAY)
            )
            SELECT o.activity_id AS activity_id,
                   a.title AS activity_name,
                   COUNT(DISTINCT o.user_id) AS co_view_count
            FROM activity_views o
            JOIN (SELECT DISTINCT user_id
                  FROM activity_views
                  WHERE activity_id = #{activityId}) v
              ON v.user_id = o.user_id
            JOIN activity a
              ON a.id = o.activity_id
             AND a.deleted = 0
            WHERE o.activity_id <> #{activityId}
            GROUP BY o.activity_id, a.title
            ORDER BY co_view_count DESC
            LIMIT 10
            """)
    List<LogRecommendationVO.RelatedActivity> selectRelatedActivities(
            @Param("activityId") Long activityId, @Param("days") int days);

    /** 清空全部日志（物理删除，含已逻辑删除的数据） */
    @Delete("DELETE FROM sys_log")
    int purgeAll();
}
