package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.annotation.Idempotent;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.LogQuery;
import com.aiapp.activityassistant.service.LogService;
import com.aiapp.activityassistant.vo.LogBehaviorVO;
import com.aiapp.activityassistant.vo.LogOverviewVO;
import com.aiapp.activityassistant.vo.LogRecommendationVO;
import com.aiapp.activityassistant.vo.SysLogVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Spring Web 控制器：日志中心（概览统计、日志分页、模块筛选与清空）。
 *
 * <p>类级要求 {@code log:view} 权限，清空操作额外要求 {@code log:manage}，
 * 属于高风险动作。日志数据来源包括操作审计与用户行为采集，查询类接口只读，
 * 不影响业务数据。</p>
 */
@Tag(name = "日志中心")
@RestController
@RequestMapping("/logs")
@RequiredArgsConstructor
@RequiresPermissions("log:view")
public class LogController {

    private final LogService logService;

    /**
     * 分页查询系统日志。
     *
     * <p>支持按模块、时间区间、关键词组合筛选，条件为空时按时间倒序返回全部，
     * 查询参数结构与前端日志筛选表单一一对应。</p>
     *
     * @param query 日志查询条件与分页参数
     * @return 日志分页结果
     */
    @Operation(summary = "分页查询日志")
    @GetMapping("/page")
    public Result<PageVO<SysLogVO>> page(LogQuery query) {
        return Result.success(logService.page(query));
    }

    /**
     * 获取日志概览统计。
     *
     * <p>返回日志总量、按级别与按模块的分布，以及近段时间的趋势，供日志中心顶部卡片展示。</p>
     *
     * @return 日志概览视图对象
     */
    @Operation(summary = "日志概览统计")
    @GetMapping("/overview")
    public Result<LogOverviewVO> overview() {
        return Result.success(logService.overview());
    }

    /**
     * 获取全部日志模块名。
     *
     * <p>用于筛选下拉框的候选项，来源于已产生的日志，模块名不预先枚举。</p>
     *
     * @return 模块名列表
     */
    @Operation(summary = "日志模块列表（筛选项）")
    @GetMapping("/modules")
    public Result<List<String>> modules() {
        return Result.success(logService.modules());
    }

    /**
     * 获取行为分析结果。
     *
     * <p>统计指定回溯窗口内的热门活动与活跃时段，数据由用户行为日志聚合而来；
     * {@code days} 缺省为 7 天。</p>
     *
     * @param days 回溯天数
     * @return 行为分析视图对象
     */
    @Operation(summary = "行为分析：热门活动与活跃时段")
    @GetMapping("/behavior")
    public Result<LogBehaviorVO> behavior(@RequestParam(defaultValue = "7") int days) {
        return Result.success(logService.behavior(days));
    }

    /**
     * 获取基于共现行为的活动推荐。
     *
     * <p>依据「看过该活动的用户还看过」的共现关系产出推荐列表，共现数据不足时
     * 返回空列表而非兜底热门，前端需自行处理空态。</p>
     *
     * @param activityId 参照活动主键
     * @return 推荐结果视图对象
     */
    @Operation(summary = "相关推荐：看过该活动的用户还看过")
    @GetMapping("/recommend")
    public Result<LogRecommendationVO> recommend(@RequestParam Long activityId) {
        return Result.success(logService.recommend(activityId));
    }

    /**
     * 清空全部日志。
     *
     * <p>不可逆操作，需 {@code log:manage} 权限；幂等前缀为 {@code log:clear}，
     * 窗口 3 秒，避免误触或重复提交造成重复删除。</p>
     *
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "清空全部日志")
    @DeleteMapping
    @RequiresPermissions("log:manage")
    @Idempotent(prefix = "log:clear", ttl = 3)
    public Result<Void> clear() {
        logService.clear();
        return Result.success();
    }
}
