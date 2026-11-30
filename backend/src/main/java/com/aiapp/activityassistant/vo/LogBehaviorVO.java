package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 响应 VO：日志中心 - 行为分析。
 *
 * <p>数据全部来自 sys_log 的聚合结果：热门活动按活动详情接口的访问次数统计，
 * 活跃时段按日志产生的小时分布统计，用于观察系统使用习惯。</p>
 */
@Data
@Schema(description = "日志行为分析")
public class LogBehaviorVO {

    @Schema(description = "统计范围（天）")
    private Integer days;

    @Schema(description = "热门活动 Top10（按活动详情访问次数）")
    private List<HotActivity> hotActivities = new ArrayList<>();

    @Schema(description = "活跃时段分布（0-23 点，缺失小时补 0）")
    private List<ActiveHour> activeHours = new ArrayList<>();

    /**
     * 热门活动条目。
     */
    @Data
    @Schema(description = "热门活动条目")
    public static class HotActivity {

        @Schema(description = "活动 ID")
        private Long activityId;

        @Schema(description = "活动标题")
        private String activityName;

        @Schema(description = "访问次数")
        private Integer visitCount;
    }

    /**
     * 小时活跃度条目。
     */
    @Data
    @Schema(description = "小时活跃度条目")
    public static class ActiveHour {

        @Schema(description = "小时（0-23）")
        private Integer hour;

        @Schema(description = "日志条数")
        private Integer total;
    }
}
