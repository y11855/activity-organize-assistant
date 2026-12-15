package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 响应 VO：单个选项被选择的次数，用于前端渲染柱状图。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "选项选择次数")
public class OptionCountVO {

    @Schema(description = "选项文案")
    private String label;

    @Schema(description = "被选择次数")
    private Integer count;
}
