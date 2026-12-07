package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.annotation.Idempotent;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.ReminderCreateDTO;
import com.aiapp.activityassistant.dto.ReminderUpdateDTO;
import com.aiapp.activityassistant.service.ReminderService;
import com.aiapp.activityassistant.vo.ReminderVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * Spring Web 控制器：提醒管理接口（创建、取消、查询）。
 *
 * <p>整类要求 {@code reminder:view} 权限。提醒分为活动前定时提醒与自定义时间提醒两类，
 * 只有待触发状态的提醒可修改或取消，已触发的提醒仅保留在记录中，实际触发由
 * 定时任务统一扫描并发送。</p>
 */
@Tag(name = "提醒管理")
@RestController
@RequestMapping("/reminders")
@RequiredArgsConstructor
@RequiresPermissions("reminder:view")
public class ReminderController {

    private final ReminderService reminderService;

    /**
     * 创建提醒。
     *
     * <p>需指定所属活动、接收对象与触发时间，创建后进入待触发状态等待定时任务投递；
     * 幂等前缀为 {@code reminder:create}，窗口 3 秒，避免重复创建同一提醒。</p>
     *
     * @param dto 提醒配置
     * @return 新提醒主键
     */
    @Operation(summary = "创建提醒")
    @PostMapping
    @Idempotent(prefix = "reminder:create", ttl = 3)
    public Result<Long> create(@Valid @RequestBody ReminderCreateDTO dto) {
        return Result.success(reminderService.create(dto));
    }

    /**
     * 取消提醒。
     *
     * <p>取消后定时任务不再扫描到该提醒，已发送的历史通知不回收；
     * 重复取消视为成功，幂等前缀为 {@code reminder:cancel}，窗口 3 秒。</p>
     *
     * @param id 提醒主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "取消提醒（活动前定时提醒可取消）")
    @DeleteMapping("/{id}")
    @Idempotent(prefix = "reminder:cancel", ttl = 3)
    public Result<Void> cancel(@PathVariable Long id) {
        reminderService.cancel(id);
        return Result.success();
    }

    /**
     * 更新提醒内容或触发时间。
     *
     * <p>仅待触发状态可修改，已触发的提醒修改无效；创建者可把触发时间改为任意自定义时刻。
     * 幂等前缀为 {@code reminder:update}，窗口 3 秒。</p>
     *
     * @param id 提醒主键
     * @param dto 更新内容
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "更新提醒（标题/内容/触发时间），仅待触发可改；创建者可自定义提醒时间")
    @PutMapping("/{id}")
    @Idempotent(prefix = "reminder:update", ttl = 3)
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody ReminderUpdateDTO dto) {
        reminderService.update(id, dto);
        return Result.success();
    }

    /**
     * 查询指定活动下的全部提醒。
     *
     * <p>返回该活动的提醒配置及其触发状态，用于提醒设置面板展示。</p>
     *
     * @param activityId 活动主键
     * @return 提醒视图对象列表
     */
    @Operation(summary = "获取活动下的提醒列表")
    @GetMapping
    public Result<List<ReminderVO>> listByActivity(@RequestParam Long activityId) {
        return Result.success(reminderService.listByActivity(activityId));
    }

    /**
     * 查询接收对象为当前登录用户的提醒。
     *
     * <p>用于个人提醒中心，按触发时间排序，包含跨活动汇总的提醒。</p>
     *
     * @return 提醒视图对象列表
     */
    @Operation(summary = "发给我的提醒列表")
    @GetMapping("/my")
    public Result<List<ReminderVO>> listMine() {
        return Result.success(reminderService.listMine());
    }
}
