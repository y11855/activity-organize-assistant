package com.aiapp.activityassistant.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 响应 VO：全局搜索聚合结果。
 *
 * <p>一次请求返回多个业务模块的命中项，按模块分组。当 {@code type=all} 时每组只返回
 * 前 {@code size} 条预览，前端通过「查看全部」进入单模块分页；指定模块时只返回该模块的分页结果。</p>
 */
@Data
@Schema(description = "全局搜索结果")
public class GlobalSearchVO {

    @Schema(description = "本次检索的关键词")
    private String keyword;

    @Schema(description = "当前检索的模块：all / activity / questionnaire / task / reminder")
    private String type = "all";

    @Schema(description = "当前结果集总条数：全部模式为各模块之和，单模块模式为该模块命中数")
    private Integer total = 0;

    @Schema(description = "当前页码，从 1 开始")
    private Integer page = 1;

    @Schema(description = "每页条数；全部模式下为每个模块的预览条数")
    private Integer size = 5;

    @Schema(description = "各模块命中总数，供前端标签页展示")
    private Map<String, Integer> counts = new LinkedHashMap<>();

    @Schema(description = "按业务模块分组的结果")
    private List<Group> groups = new ArrayList<>();

    /**
     * 单个业务模块的命中结果。
     */
    @Data
    @NoArgsConstructor
    @Schema(description = "搜索结果分组")
    public static class Group {

        @Schema(description = "模块编码：activity / questionnaire / task / reminder")
        private String type;

        @Schema(description = "模块中文名")
        private String label;

        @Schema(description = "该模块命中总数")
        private Integer total = 0;

        @Schema(description = "该模块当前页的命中条目")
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
