package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.ActivityEventLogSaveDTO;
import com.aiapp.activityassistant.service.ActivityEventLogService;
import com.aiapp.activityassistant.vo.ActivityEventLogVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Spring Web 控制器：活动事件日志（活动期间记录事件/亮点/问题，用于 AI 复盘）。
 *
 * <p>事件日志是活动执行过程中的现场记录，也是生成复盘总结的素材来源；
 * 路径上的活动主键决定归属，所有操作都在指定活动的范围内校验。</p>
 */
@Tag(name = "活动事件日志")
@RestController
@RequestMapping("/activities/{activityId}/event-logs")
@RequiredArgsConstructor
public class ActivityEventLogController {

    private final ActivityEventLogService eventLogService;

    /**
     * 记录一条活动事件。
     *
     * <p>事件类型区分亮点与问题等类别，记录后立即参与复盘素材汇总；
     * 仅活动发起人与执行成员可写入。</p>
     *
     * @param activityId 活动主键
     * @param dto 事件内容
     * @return 新事件日志主键
     */
    @Operation(summary = "记录一条活动事件")
    @PostMapping
    public Result<Long> add(@PathVariable Long activityId, @Valid @RequestBody ActivityEventLogSaveDTO dto) {
        return Result.success(eventLogService.add(activityId, dto));
    }

    /**
     * 查询指定活动的事件日志。
     *
     * <p>按事件发生时间倒序返回，可按事件类型过滤；不分页，适合单场活动的事件量级。</p>
     *
     * @param activityId 活动主键
     * @param eventType 事件类型过滤条件，为空时返回全部
     * @return 事件日志列表
     */
    @Operation(summary = "活动事件列表（按发生时间倒序）")
    @GetMapping
    public Result<List<ActivityEventLogVO>> list(@PathVariable Long activityId,
            @RequestParam(required = false) Integer eventType) {
        return Result.success(eventLogService.listByActivity(activityId, eventType));
    }

    /**
     * 删除一条活动事件。
     *
     * <p>需同时校验事件归属，防止通过其他活动路径删除他人事件；删除后不再进入复盘汇总。</p>
     *
     * @param activityId 活动主键
     * @param id 事件日志主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "删除一条活动事件")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long activityId, @PathVariable Long id) {
        eventLogService.delete(activityId, id);
        return Result.success();
    }
}
