package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.annotation.Idempotent;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.TaskAssignDTO;
import com.aiapp.activityassistant.service.TaskService;
import com.aiapp.activityassistant.vo.MyTaskVO;
import com.aiapp.activityassistant.vo.TaskVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Spring Web 控制器：任务分工相关接口（派发、完成、按活动 / 我的任务查询）。
 *
 * <p>整类要求 {@code task:view} 权限；写操作统一带 {@link Idempotent}，
 * 避免重复派发产生重复任务或重复通知。任务状态在「待确认 → 执行中 → 已完成」
 * 之间流转，完成操作不可回退到执行中。</p>
 */
@Tag(name = "任务分工")
@RestController
@RequestMapping("/tasks")
@RequiredArgsConstructor
@RequiresPermissions("task:view")
public class TaskController {

    private final TaskService taskService;

    /**
     * 派发单条任务给指定成员。
     *
     * <p>活动须处于已发布状态，派发后任务进入待确认并通知负责人；幂等前缀为
     * {@code task:assign}，窗口 3 秒。</p>
     *
     * @param dto 任务内容与负责人信息
     * @return 新任务主键
     */
    @Operation(summary = "派发任务")
    @PostMapping
    @Idempotent(prefix = "task:assign", ttl = 3)
    public Result<Long> assign(@Valid @RequestBody TaskAssignDTO dto) {
        return Result.success(taskService.assign(dto));
    }

    /**
     * 在指定活动下批量派发任务。
     *
     * <p>活动主键以查询参数给出，任务明细取自请求体；整批成功或失败，不做部分提交。
     * 幂等前缀为 {@code task:batch-assign}，窗口 3 秒。</p>
     *
     * @param activityId 活动主键
     * @param tasks 任务明细列表
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "批量派发任务")
    @PostMapping("/batch")
    @Idempotent(prefix = "task:batch-assign", ttl = 3)
    public Result<Void> batchAssign(@RequestParam Long activityId, @RequestBody List<TaskAssignDTO> tasks) {
        taskService.batchAssign(activityId, tasks);
        return Result.success();
    }

    /**
     * 将任务标记为已完成。
     *
     * <p>仅任务负责人或活动发起人可操作，重复完成不报错；幂等前缀为 {@code task:complete}，
     * 窗口 3 秒。</p>
     *
     * @param id 任务主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "标记任务完成")
    @PutMapping("/{id}/complete")
    @Idempotent(prefix = "task:complete", ttl = 3)
    public Result<Void> complete(@PathVariable Long id) {
        taskService.complete(id);
        return Result.success();
    }

    /**
     * 查询指定活动下的全部任务。
     *
     * <p>返回结果不做分页，用于活动详情页的任务分工面板整体渲染。</p>
     *
     * @param activityId 活动主键
     * @return 任务视图对象列表
     */
    @Operation(summary = "获取活动下的任务列表")
    @GetMapping
    public Result<List<TaskVO>> listByActivity(@RequestParam Long activityId) {
        List<TaskVO> result = taskService.listByActivity(activityId).stream().map(task -> {
            TaskVO vo = new TaskVO();
            BeanUtils.copyProperties(task, vo);
            return vo;
        }).toList();
        return Result.success(result);
    }

    /**
     * 分页查询分配给当前登录用户的任务。
     *
     * <p>按负责人过滤，可选按状态筛选（如仅看待确认 / 执行中），并附带所属活动信息。</p>
     *
     * @param status 任务状态过滤条件，为空时不过滤
     * @param query 分页参数
     * @return 我的任务分页结果
     */
    @Operation(summary = "分页获取我的任务（仅分配给自己的，支持状态过滤）")
    @GetMapping("/mine")
    public Result<PageVO<MyTaskVO>> listMine(@RequestParam(required = false) Integer status, PageQuery query) {
        return Result.success(taskService.listMine(status, query));
    }
}
