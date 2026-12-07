package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.service.GlobalSearchService;
import com.aiapp.activityassistant.vo.GlobalSearchVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spring Web 控制器：全局搜索接口。
 *
 * <p>顶栏搜索框调用该接口，一次返回当前用户有权访问的活动、问卷、任务与提醒，
 * 各模块结果分别受对应的查看权限与数据归属约束；支持按模块筛选与分页。</p>
 */
@Tag(name = "全局搜索")
@RestController
@RequestMapping("/search")
@RequiredArgsConstructor
public class SearchController {

    private final GlobalSearchService globalSearchService;

    /**
     * 跨模块搜索。
     *
     * @param keyword 搜索关键词，为空时返回空结果
     * @param type    模块筛选：all（默认）、activity、questionnaire、task、reminder
     * @param query   分页参数，单模块模式下生效
     * @return 按模块分组的命中结果与各模块命中数
     */
    @Operation(summary = "跨模块全局搜索（活动/问卷/任务/提醒）")
    @GetMapping
    public Result<GlobalSearchVO> search(
            @Parameter(description = "搜索关键词") @RequestParam(required = false) String keyword,
            @Parameter(description = "模块筛选：all/activity/questionnaire/task/reminder")
            @RequestParam(required = false, defaultValue = "all") String type,
            PageQuery query) {
        return Result.success(globalSearchService.search(keyword, type, query));
    }
}
