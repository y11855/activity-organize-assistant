package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.service.DashboardService;
import com.aiapp.activityassistant.vo.DashboardOverviewVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spring Web 控制器：数据大屏，仅返回当前登录账号相关的数据。
 *
 * <p>要求 {@code activity:view} 权限；所有统计以当前登录用户为维度聚合，
 * 不做跨账号的数据穿透，因此不存在越权查看他人数据的问题。</p>
 */
@Tag(name = "数据大屏")
@RestController
@RequestMapping("/dashboard")
@RequiredArgsConstructor
@RequiresPermissions("activity:view")
public class DashboardController {

    private final DashboardService dashboardService;

    /**
     * 获取数据大屏概览。
     *
     * <p>汇总本人活动数量、进行中与已完成情况、待办任务与报名人数等指标，
     * 实时统计不缓存，多次刷新结果一致但不保证强一致快照。</p>
     *
     * @return 大屏概览视图对象
     */
    @Operation(summary = "大屏概览（当前账号维度）")
    @GetMapping("/overview")
    public Result<DashboardOverviewVO> overview() {
        return Result.success(dashboardService.overview(UserContext.getCurrentUserId()));
    }
}
