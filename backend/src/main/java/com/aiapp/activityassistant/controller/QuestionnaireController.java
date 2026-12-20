package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.annotation.Idempotent;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.QuestionnaireSaveDTO;
import com.aiapp.activityassistant.dto.ResponseSubmitDTO;
import com.aiapp.activityassistant.service.QuestionnaireService;
import com.aiapp.activityassistant.vo.QuestionnaireResponseVO;
import com.aiapp.activityassistant.vo.QuestionnaireVO;
import com.aiapp.activityassistant.vo.ResponseStatisticsVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Spring Web 控制器：问卷管理接口（生成、发布、填写、统计、导出等）。
 *
 * 整类要求 {@code questionnaire:view} 权限，接口按「生成 → 编辑 → 发布 → 报名填写 →
 * 统计导出」的链路分组。问卷状态决定可执行的操作：草稿态可编辑，已发布可填写与统计，
 * 截止后不再接收答卷。写操作均带 {@code @Idempotent} 幂等保护，防止重复生成或重复提交答卷。
 */
@Tag(name = "问卷管理")
@RestController
@RequestMapping("/questionnaires")
@RequiredArgsConstructor
@RequiresPermissions("questionnaire:view")
public class QuestionnaireController {

    private final QuestionnaireService questionnaireService;

    /**
     * 为指定活动生成报名问卷。
     *
     * 由 AI 依据活动信息产出问题与选项，生成结果为草稿态，需发布后成员才可填写；
     * 幂等前缀为 {@code questionnaire:generate}，窗口 5 秒以覆盖模型调用耗时。
     *
     * @param activityId 活动主键
     * @return 新问卷主键
     */
    @Operation(summary = "为活动生成问卷")
    @PostMapping("/generate")
    @Idempotent(prefix = "questionnaire:generate", ttl = 5)
    public Result<Long> generate(@RequestParam Long activityId) {
        return Result.success(questionnaireService.generate(activityId));
    }

    /**
     * 查询指定活动下的问卷列表。
     *
     * 一个活动可能包含多个问卷（如报名问卷与反馈问卷），返回列表不做分页。
     * 未发布问卷只对发起人可见。
     *
     * @param activityId 活动主键
     * @return 问卷视图对象列表
     */
    @Operation(summary = "按活动查询问卷列表")
    @GetMapping
    public Result<List<QuestionnaireVO>> listByActivity(@RequestParam Long activityId) {
        return Result.success(questionnaireService.listByActivity(activityId));
    }

    /**
     * 发布问卷。
     *
     * 发布后问卷对成员开放填写，且不再允许修改题目结构；重复发布由
     * {@code questionnaire:publish} 幂等前缀（窗口 3 秒）拦截。
     *
     * @param id 问卷主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "发布问卷")
    @PutMapping("/{id}/publish")
    @Idempotent(prefix = "questionnaire:publish", ttl = 3)
    public Result<Void> publish(@PathVariable Long id) {
        questionnaireService.publish(id);
        return Result.success();
    }

    /**
     * 截止问卷。
     *
     * 截止后拒绝新的答卷提交，已有报名数据保留并仍可统计与导出；
     * 幂等前缀为 {@code questionnaire:close}，窗口 3 秒。
     *
     * @param id 问卷主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "截止问卷")
    @PutMapping("/{id}/close")
    @Idempotent(prefix = "questionnaire:close", ttl = 3)
    public Result<Void> close(@PathVariable Long id) {
        questionnaireService.close(id);
        return Result.success();
    }

    /**
     * 编辑问卷内容与封面。
     *
     * 整体覆盖问卷的标题、描述、封面与题目结构，仅草稿态问卷可编辑；
     * 幂等前缀为 {@code questionnaire:update}，窗口 3 秒。
     *
     * @param id 问卷主键
     * @param dto 编辑后的问卷内容
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "编辑问卷（含封面）")
    @PutMapping("/{id}")
    @Idempotent(prefix = "questionnaire:update", ttl = 3)
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody QuestionnaireSaveDTO dto) {
        questionnaireService.update(id, dto);
        return Result.success();
    }

    /**
     * 分页查询当前用户作为发起人的问卷。
     *
     * 覆盖本人所有活动下的问卷，包含草稿态，用于「我发布的」管理列表；
     * type 区分展示报名问卷还是反馈问卷，不传时按报名问卷处理。
     *
     * @param query 分页参数
     * @param type 问卷类型：1报名问卷 2反馈问卷，为空按报名问卷处理
     * @return 问卷分页结果
     */
    @Operation(summary = "分页获取我的问卷列表（可按类型筛选）")
    @GetMapping("/mine")
    public Result<PageVO<QuestionnaireVO>> listMine(PageQuery query,
            @RequestParam(required = false) Integer type) {
        return Result.success(questionnaireService.listMine(query, type));
    }

    /**
     * 分页查询全部已发布问卷。
     *
     * 面向所有登录用户的公开列表，用于发现可报名的活动；草稿与已截止问卷不在此列。
     *
     * @param query 分页参数
     * @return 问卷分页结果
     */
    @Operation(summary = "分页获取全部已发布问卷（所有登录用户可查看与填写）")
    @GetMapping("/published")
    public Result<PageVO<QuestionnaireVO>> listPublished(PageQuery query) {
        return Result.success(questionnaireService.listPublished(query));
    }

    /**
     * 分页查询当前用户已填写过的问卷。
     *
     * 以答卷记录为依据反查问卷，用于「我的报名」列表；type 区分展示报名问卷还是反馈问卷，
     * 不传时按报名问卷处理，保持原有行为。
     *
     * @param query 分页参数
     * @param type 问卷类型：1报名问卷 2反馈问卷，为空按报名问卷处理
     * @return 问卷分页结果
     */
    @Operation(summary = "分页获取当前用户已填写过的问卷（可按类型筛选）")
    @GetMapping("/registered")
    public Result<PageVO<QuestionnaireVO>> listRegistered(PageQuery query,
            @RequestParam(required = false) Integer type) {
        return Result.success(questionnaireService.listRegistered(query, type));
    }

    /**
     * 分页查询当前用户点赞过的问卷。
     *
     * 依据点赞记录反查问卷，点赞与取消点赞会实时影响该列表。
     *
     * @param query 分页参数
     * @return 问卷分页结果
     */
    @Operation(summary = "分页获取当前用户点赞过的问卷")
    @GetMapping("/liked")
    public Result<PageVO<QuestionnaireVO>> listLiked(PageQuery query) {
        return Result.success(questionnaireService.listLiked(query));
    }

    /**
     * 分页获取为当前用户推荐的问卷。
     *
     * 推荐依据来自用户行为数据（浏览、报名、点赞等），由离线任务产出的画像驱动；
     * 画像缺失时回退为普通已发布问卷列表，保证列表不为空。
     *
     * @param query 分页参数
     * @return 问卷分页结果
     */
    @Operation(summary = "分页获取为当前用户推荐的活动问卷")
    @GetMapping("/recommended")
    public Result<PageVO<QuestionnaireVO>> listRecommended(PageQuery query) {
        return Result.success(questionnaireService.listRecommended(query));
    }

    /**
     * 点赞问卷。
     *
     * 仅已发布问卷可点赞，同一用户重复点赞不累加计数；幂等前缀为
     * {@code questionnaire:like}，窗口 2 秒，仅用于拦截短时间内的重复点击。
     *
     * @param id 问卷主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "点赞问卷")
    @PostMapping("/{id}/like")
    // 防止重复提交点赞请求
    @Idempotent(prefix = "questionnaire:like", ttl = 2)
    public Result<Void> like(@PathVariable Long id) {
        questionnaireService.like(id);
        return Result.success();
    }

    /**
     * 取消点赞。
     *
     * 未点赞时重复调用仍返回成功，便于前端直接重试或连续点击。
     *
     * @param id 问卷主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "取消点赞")
    @DeleteMapping("/{id}/like")
    public Result<Void> unlike(@PathVariable Long id) {
        questionnaireService.unlike(id);
        return Result.success();
    }

    /**
     * 按主键获取问卷详情。
     *
     * 用于填写页渲染题目与选项；已截止问卷仍可查看题目，但提交答卷会被拒绝。
     *
     * @param id 问卷主键
     * @return 问卷详情视图对象
     */
    @Operation(summary = "按 ID 获取问卷详情（填写页）")
    @GetMapping("/{id}")
    public Result<QuestionnaireVO> detail(@PathVariable Long id) {
        return Result.success(questionnaireService.detail(id));
    }

    /**
     * 提交答卷。
     *
     * 仅已发布且未截止的问卷可提交，必填项由 {@link Valid} 校验；同一用户对同一问卷
     * 同一用户在同一问卷下只保留一条报名记录：已提交过的会原地更新，
     * 因此用户重新打开问卷修改答案不会产生重复报名；3 秒内的连点由 {@code questionnaire:submit} 幂等前缀拦截。
     *
     * @param id 问卷主键
     * @param dto 答案内容
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "提交答卷")
    @PostMapping("/{id}/responses")
    @Idempotent(prefix = "questionnaire:submit", ttl = 3)
    public Result<Void> submitResponse(@PathVariable Long id, @Valid @RequestBody ResponseSubmitDTO dto) {
        questionnaireService.submitResponse(id, dto);
        return Result.success();
    }

    /**
     * 查询我在指定问卷下已提交的答卷，用于填写页回显与修改。
     *
     * 未报名时返回 null（HTTP 仍为 200），前端据此切换「提交报名 / 更新报名信息」。
     *
     * @param id 问卷主键
     * @return 我的答卷，未报名时为 null
     */
    @Operation(summary = "查询我的答卷")
    @GetMapping("/{id}/my-response")
    public Result<QuestionnaireResponseVO> getMyResponse(@PathVariable Long id) {
        return Result.success(questionnaireService.getMyResponse(id));
    }

    /**
     * 查询报名人员明细。
     *
     * 仅问卷发起人可查看，可按报名状态（如待确认、已通过、已拒绝）筛选；
     * 返回结果不做分页，用于报名管理表格整体渲染。
     *
     * @param id 问卷主键
     * @param status 报名状态过滤条件，为空时返回全部
     * @return 报名明细列表
     */
    @Operation(summary = "报名人员明细列表（可按状态筛选）")
    @GetMapping("/{id}/responses")
    public Result<List<QuestionnaireResponseVO>> listResponses(@PathVariable Long id,
            @RequestParam(required = false) Integer status) {
        return Result.success(questionnaireService.listResponses(id, status));
    }

    /**
     * 获取报名统计看板数据。
     *
     * 汇总总人数、各状态分组数量与按日报名趋势，供图表直接消费；统计实时计算，
     * 不做缓存，报名量很大时响应时间会相应增加。
     *
     * @param id 问卷主键
     * @return 统计视图对象
     */
    @Operation(summary = "报名统计看板（总人数/状态分组/按日时间线）")
    @GetMapping("/{id}/statistics")
    public Result<ResponseStatisticsVO> statistics(@PathVariable Long id) {
        return Result.success(questionnaireService.statistics(id));
    }

    /**
     * 导出报名人员名单为 Excel。
     *
     * 直接返回二进制流而非统一响应体，文件名经 URL 编码以兼容中文；
     * 内容与报名明细接口一致，便于线下分发。
     *
     * @param id 问卷主键
     * @return 携带附件响应头的 xlsx 字节流
     */
    @Operation(summary = "导出报名人员 Excel")
    @GetMapping("/{id}/responses/export")
    public ResponseEntity<byte[]> exportResponses(@PathVariable Long id) {
        byte[] data = questionnaireService.exportResponses(id);
        String filename = URLEncoder.encode("报名人员名单.xlsx", StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
        headers.setContentDispositionFormData("attachment", filename);
        headers.setContentLength(data.length);
        return ResponseEntity.ok().headers(headers).body(data);
    }
}
