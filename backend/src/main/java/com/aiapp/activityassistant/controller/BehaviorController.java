package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.BehaviorReportDTO;
import com.aiapp.activityassistant.service.QuestionnaireService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spring Web 控制器：用户行为采集（问卷页停留时长、点赞），数据经 Kafka 交给 Flink 计算推荐。
 *
 * <p>采集是「即发即忘」的旁路链路：接口只做参数校验并投递消息，不等待下游处理，
 * 因此 Kafka 或 Flink 不可用时也不影响主业务流程，最多丢失当次行为样本。</p>
 */
@Tag(name = "用户行为采集")
@RestController
@RequestMapping("/behaviors")
@RequiredArgsConstructor
public class BehaviorController {

    private final QuestionnaireService questionnaireService;

    /**
     * 上报用户行为事件。
     *
     * <p>事件内容由 {@code dto} 区分类型（停留时长、点赞等），服务端补充用户与时间信息后
     * 投递到行为主题；接口不返回业务数据，前端无需关心下游处理结果。</p>
     *
     * @param dto 行为上报内容
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "上报用户行为（停留时长 / 点赞）")
    @PostMapping
    public Result<Void> report(@Valid @RequestBody BehaviorReportDTO dto) {
        questionnaireService.reportBehavior(dto);
        return Result.success();
    }
}
