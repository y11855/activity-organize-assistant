package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.annotation.Idempotent;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.ActivityGenerateDTO;
import com.aiapp.activityassistant.dto.ActivitySaveDTO;
import com.aiapp.activityassistant.service.ActivitySearchService;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.vo.ActivityDraftVO;
import com.aiapp.activityassistant.vo.ActivitySearchVO;
import com.aiapp.activityassistant.vo.ActivityVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spring Web 控制器：活动管理接口（创建、AI 草稿、发布、取消、复盘等）。
 *
 * <p>整类默认要求 {@code activity:view} 权限，接口按「草稿生成 → 编辑预览 → 确认发布 →
 * 执行通知 → 复盘总结」的业务链路分组；写操作均标注 {@link Idempotent}，
 * 防止前端重复提交产生多份草稿或重复通知成员。</p>
 */
@Tag(name = "活动管理")
@RestController
@RequestMapping("/activities")
@RequiredArgsConstructor
@RequiresPermissions("activity:view")
public class ActivityController {

    private final ActivityService activityService;
    private final ActivitySearchService activitySearchService;

    /**
     * 创建活动并触发 Agent 全流程起草。
     *
     * <p>写库后异步生成任务分工、物料、报名问卷与提醒等草稿，此时活动处于待确认状态，
     * 需调用发布接口才会正式生效；幂等前缀为 {@code activity:create}，窗口 3 秒，
     * 用于拦截同一发起人的重复点击。</p>
     *
     * @param dto 活动基础信息，受 {@link Valid} 校验
     * @return 新活动主键
     */
    @Operation(summary = "一句话发起活动（触发 Agent 全流程）")
    @PostMapping
    @Idempotent(prefix = "activity:create", ttl = 3)
    public Result<Long> create(@Valid @RequestBody ActivitySaveDTO dto) {
        return Result.success(activityService.create(dto));
    }

    /**
     * 分页查询当前登录用户作为发起人的活动。
     *
     * <p>仅返回本人创建的数据，不再叠加 {@code activity:view} 之外的其他权限判断，
     * 避免越权看到他人草稿。</p>
     *
     * @param query 分页参数
     * @return 活动分页结果
     */
    @Operation(summary = "分页获取我创建的活动列表")
    @GetMapping("/mine")
    public Result<PageVO<ActivityVO>> listMine(PageQuery query) {
        return Result.success(activityService.listMine(query));
    }

    /**
     * 分页查询当前登录用户作为参与成员的活动。
     *
     * <p>按成员身份而非发起人身份过滤，用于「我的参与」列表展示。</p>
     *
     * @param query 分页参数
     * @return 活动分页结果
     */
    @Operation(summary = "分页获取我作为参与成员的活动列表（我的参与）")
    @GetMapping("/participated")
    public Result<PageVO<ActivityVO>> listParticipated(PageQuery query) {
        return Result.success(activityService.listParticipated(query));
    }

    /**
     * 按关键词全文搜索可报名活动。
     *
     * <p>匹配标题、介绍、地点与标签，结果仅包含已发布且仍可报名的活动，
     * 草稿与已取消活动不参与检索。</p>
     *
     * @param keyword 搜索关键词
     * @param query 分页参数
     * @return 活动检索分页结果
     */
    @Operation(summary = "全文搜索可报名活动（标题/介绍/地点/标签）")
    @GetMapping("/search")
    public Result<PageVO<ActivitySearchVO>> search(@RequestParam String keyword, PageQuery query) {
        return Result.success(activitySearchService.search(keyword, query));
    }

    /**
     * 查询活动详情。
     *
     * <p>返回活动主体信息以及任务分工、物料等摘要，供详情页直接渲染。</p>
     *
     * @param id 活动主键
     * @return 活动详情视图对象
     */
    @Operation(summary = "获取活动详情")
    @GetMapping("/{id}")
    public Result<ActivityVO> detail(@PathVariable Long id) {
        return Result.success(activityService.detail(id));
    }

    /**
     * 取消活动。
     *
     * <p>取消后关联的报名问卷自动截止、待触发的提醒不再发送；当 {@code deleteRecord}
     * 为 {@code true} 时额外删除活动记录。幂等前缀为 {@code activity:cancel}，
     * 窗口 3 秒，重复提交直接返回成功。</p>
     *
     * @param id 活动主键
     * @param deleteRecord 是否同时删除活动记录，默认保留
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "取消活动（可选是否删除活动记录；问卷自动截止）")
    @PutMapping("/{id}/cancel")
    @Idempotent(prefix = "activity:cancel", ttl = 3)
    public Result<Void> cancel(@PathVariable Long id,
            @RequestParam(value = "deleteRecord", defaultValue = "false") boolean deleteRecord) {
        activityService.cancel(id, deleteRecord);
        return Result.success();
    }

    /**
     * 按勾选的生成项触发 AI 生成活动内容草稿。
     *
     * <p>仅覆盖 {@code options} 中勾选的类别（如任务分工、物料、报名问卷、提醒），
     * 未勾选部分保留原有草稿；生成结果为待确认状态，不会直接推送给成员。
     * 幂等前缀为 {@code activity:generate}，窗口 5 秒以覆盖 AI 调用耗时。</p>
     *
     * @param id 活动主键
     * @param options 生成项开关集合
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "触发 AI 生成活动内容草稿（按勾选的生成项）")
    @PostMapping("/{id}/generate")
    @Idempotent(prefix = "activity:generate", ttl = 5)
    public Result<Void> generate(@PathVariable Long id, @RequestBody ActivityGenerateDTO options) {
        activityService.generate(id, options);
        return Result.success();
    }

    /**
     * 获取 AI 生成的内容草稿。
     *
     * <p>供发起人在发布前预览与编辑；草稿尚未发布时为待确认状态，不影响成员侧的可见数据。</p>
     *
     * @param id 活动主键
     * @return 活动内容草稿
     */
    @Operation(summary = "获取 AI 生成的内容草稿（预览/编辑）")
    @GetMapping("/{id}/draft")
    public Result<ActivityDraftVO> draft(@PathVariable Long id) {
        return Result.success(activityService.draft(id));
    }

    /**
     * 保存发起人对 AI 生成内容的编辑。
     *
     * <p>整体覆盖草稿内容，不会触发发布与通知；幂等前缀为 {@code activity:update-draft}，
     * 窗口 3 秒。</p>
     *
     * @param id 活动主键
     * @param draft 编辑后的草稿内容
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "保存发起人对 AI 生成内容的编辑")
    @PutMapping("/{id}/draft")
    @Idempotent(prefix = "activity:update-draft", ttl = 3)
    public Result<Void> updateDraft(@PathVariable Long id, @RequestBody ActivityDraftVO draft) {
        activityService.updateDraft(id, draft);
        return Result.success();
    }

    /**
     * 确认发布活动。
     *
     * <p>将草稿中的任务分工、物料、报名问卷与提醒正式落库并进入执行中状态，
     * 同时按提醒规则生成待触发任务。仅活动发起人可操作，重复发布由
     * {@code activity:publish} 幂等前缀（窗口 5 秒）拦截。</p>
     *
     * @param id 活动主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "确认发布：正式发布任务分工/物料/问卷/提醒")
    @PutMapping("/{id}/publish")
    @Idempotent(prefix = "activity:publish", ttl = 5)
    public Result<Void> publish(@PathVariable Long id) {
        activityService.publish(id);
        return Result.success();
    }

    /**
     * 生成活动复盘总结。
     *
     * <p>汇总活动执行数据（任务完成情况、报名与出席、物料消耗等）交给 AI 产出文字复盘，
     * 通常在活动结束后调用。幂等前缀为 {@code activity:review}，窗口 10 秒，
     * 避免重复触发昂贵的模型调用。</p>
     *
     * @param id 活动主键
     * @return 复盘总结正文
     */
    @Operation(summary = "生成活动复盘总结")
    @PostMapping("/{id}/review")
    @Idempotent(prefix = "activity:review", ttl = 10)
    public Result<String> review(@PathVariable Long id) {
        return Result.success(activityService.generateReview(id));
    }

    /**
     * 确认任务分工并通知成员。
     *
     * <p>把草稿中的任务分工标记为已确认并推送通知给对应负责人，仅已发布的活动可调用；
     * 返回本次实际通知到的人数。幂等前缀为 {@code activity:confirm-tasks}，窗口 5 秒。</p>
     *
     * @param id 活动主键
     * @return 本次通知成功的成员数量
     */
    @Operation(summary = "确认任务分工并通知成员")
    @PostMapping("/{id}/confirm-tasks")
    @Idempotent(prefix = "activity:confirm-tasks", ttl = 5)
    public Result<Integer> confirmTasks(@PathVariable Long id) {
        return Result.success(activityService.confirmTasks(id));
    }
}
