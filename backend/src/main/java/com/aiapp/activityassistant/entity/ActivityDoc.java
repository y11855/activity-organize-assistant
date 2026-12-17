package com.aiapp.activityassistant.entity;

import lombok.Data;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.DateFormat;
import org.springframework.data.elasticsearch.annotations.Document;
import org.springframework.data.elasticsearch.annotations.Field;
import org.springframework.data.elasticsearch.annotations.FieldType;
import org.springframework.data.elasticsearch.annotations.Setting;

import java.time.LocalDateTime;

/**
 * Elasticsearch 文档：活动全文搜索索引（只索引已发布活动，供报名问卷页检索）
 */
@Data
@Document(indexName = "activity_search")
@Setting(settingPath = "es/activity-index-settings.json")
public class ActivityDoc {

    @Id
    private Long id;

    /**
     * 稳定排序字段：与 _score 组成 search_after 的联合排序键。
     *
     * <p>@Id 映射到 ES 的 _id，_id 不适合作为字段排序；这里单独存一份 Keyword 字符串，
     * 保证相同相关性分数的文档也有确定顺序，深分页时不重复、不遗漏。</p>
     */
    @Field(type = FieldType.Keyword)
    private String sortId;

    /** 活动名称：权重最高，用户最常按名称查找；IK 索引时细粒度分词、查询时粗粒度分词 */
    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String title;

    /** 标题拼音：用于同音字容错，输入「读数」也能命中「读书」 */
    @Field(type = FieldType.Text, analyzer = "pinyin_analyzer")
    private String titlePinyin;

    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String description;

    /** 面向参与者的活动介绍 */
    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String introduction;

    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String location;

    /** 活动属性标签编码 */
    @Field(type = FieldType.Keyword)
    private String tag;

    /** 活动属性标签中文名，可直接按「运动」「学术」等词搜索；用 IK 分词以支持部分词命中 */
    @Field(type = FieldType.Text, analyzer = "ik_max_word", searchAnalyzer = "ik_smart")
    private String tagName;

    /** 活动状态：只在搜索时保留执行中（2）的活动 */
    @Field(type = FieldType.Integer)
    private Integer status;

    @Field(type = FieldType.Date, format = DateFormat.date_hour_minute_second)
    private LocalDateTime startTime;

    @Field(type = FieldType.Date, format = DateFormat.date_hour_minute_second)
    private LocalDateTime endTime;

    @Field(type = FieldType.Date, format = DateFormat.date_hour_minute_second)
    private LocalDateTime createTime;
}
