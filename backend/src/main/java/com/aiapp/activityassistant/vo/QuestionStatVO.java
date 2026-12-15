package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 响应 VO：按题目维度聚合的答卷统计，一次返回柱状图与词云所需的全部数据。
 *
 * 选择题（single/multiple）给出每个选项的被选次数，填空题（text）给出原始文本，
 * 由前端统计词频后渲染词云。
 */
@Data
@Schema(description = "单题答卷统计")
public class QuestionStatVO {

    @Schema(description = "题目标题")
    private String question;

    @Schema(description = "题目类型: single单选 multiple多选 text填空")
    private String type;

    @Schema(description = "该题有效作答人数（答案非空的人数）")
    private Integer answeredCount;

    @Schema(description = "选项统计（仅选择题有值），按问卷中选项顺序排列，未被选择的选项计数为 0")
    private List<OptionCountVO> options;

    @Schema(description = "原始回答文本（仅填空题有值，供前端分词生成词云）")
    private List<String> textAnswers;
}
