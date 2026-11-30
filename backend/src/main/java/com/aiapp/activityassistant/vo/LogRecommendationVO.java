package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 响应 VO：日志中心 - 相关推荐。
 *
 * <p>采用规则版协同过滤（非机器学习）：找出访问过目标活动的用户，
 * 再统计这些用户共同访问过的其他活动，按共同访问人数排序。</p>
 */
@Data
@Schema(description = "日志相关推荐")
public class LogRecommendationVO {

    @Schema(description = "目标活动 ID")
    private Long activityId;

    @Schema(description = "目标活动标题")
    private String activityName;

    @Schema(description = "共同访问推荐列表（最多 10 条）")
    private List<RelatedActivity> items = new ArrayList<>();

    /**
     * 推荐活动条目。
     */
    @Data
    @Schema(description = "推荐活动条目")
    public static class RelatedActivity {

        @Schema(description = "活动 ID")
        private Long activityId;

        @Schema(description = "活动标题")
        private String activityName;

        @Schema(description = "共同访问人数")
        private Integer coViewCount;
    }
}
