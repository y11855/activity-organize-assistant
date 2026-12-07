package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 响应 VO：活动全文搜索结果（报名问卷页搜索活动用）
 */
@Data
@Schema(description = "活动搜索结果")
public class ActivitySearchVO {

    @Schema(description = "活动 ID")
    private Long id;

    @Schema(description = "活动名称")
    private String title;

    @Schema(description = "活动描述")
    private String description;

    @Schema(description = "面向参与者的活动介绍")
    private String introduction;

    @Schema(description = "活动开始时间")
    private LocalDateTime startTime;

    @Schema(description = "活动结束时间")
    private LocalDateTime endTime;

    @Schema(description = "活动地点")
    private String location;

    @Schema(description = "活动属性标签编码")
    private String tag;

    @Schema(description = "活动属性标签中文名")
    private String tagName;

    @Schema(description = "对应报名问卷 ID，为空表示该活动暂无可报名问卷")
    private Long questionnaireId;

    @Schema(description = "报名问卷封面图")
    private String coverImage;
}
