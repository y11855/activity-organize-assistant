package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * 响应 VO：全局搜索聚合结果。
 *
 * <p>一次请求返回多个业务模块的命中项，按模块分组，前端直接按组渲染，
 * 避免用户每搜一个模块就切换一次页面。</p>
 */
@Data
@Schema(description = "全局搜索结果")
public class GlobalSearchVO {

    @Schema(description = "本次检索的关键词")
    private String keyword;

    @Schema(description = "命中条目总数（各分组条数之和）")
    private Integer total = 0;

    @Schema(description = "按业务模块分组的结果")
    private List<Group> groups = new ArrayList<>();

    /**
     * 单个业务模块的命中结果。
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Schema(description = "搜索结果分组")
    public static class Group {

        @Schema(description = "模块编码：activity / questionnaire / task / reminder")
        private String type;

        @Schema(description = "模块中文名")
        private String label;

        @Schema(description = "该模块下的命中条目")
        private List<Item> items = new ArrayList<>();
    }

    /**
     * 单条命中记录，字段已转换为前端可直接展示与跳转的形式。
     */
    @Data
    @Schema(description = "搜索结果条目")
    public static class Item {

        @Schema(description = "业务主键")
        private String id;

        @Schema(description = "标题")
        private String title;

        @Schema(description = "关键词附近的摘要")
        private String snippet;

        @Schema(description = "前端跳转路径")
        private String route;

        @Schema(description = "辅助信息：状态、时间、地点、负责人等")
        private String meta;
    }
}
