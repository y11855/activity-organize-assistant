package com.aiapp.activityassistant.common.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 统一分页响应结构。
 *
 * 分页元数据统一使用 Integer：项目全局把 Long 序列化为字符串（防雪花 ID 精度丢失），
 * 分页数值若用 Long 会变成 "10" 之类字符串，前端 el-pagination 需要数字。
 */
@Data
public class PageVO<T> implements Serializable {

    /** 当前页数据 */
    private List<T> records;

    /** 总记录数 */
    private Integer total;

    /** 当前页码，从 1 开始 */
    private Integer page;

    /** 每页条数 */
    private Integer size;

    /**
     * search_after 深分页游标：下一页请求时回传；没有下一游标时为 null。
     *
     * 目前只有活动搜索（ES）返回，其余分页接口不返回该字段。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String searchAfter;

    /** 默认空分页：避免接口返回 null 导致前端渲染异常 */
    public PageVO() {
        this.records = Collections.emptyList();
        this.total = 0;
        this.page = 1;
        this.size = 10;
    }

    /**
     * 构造分页结果，入参沿用 MyBatis-Plus 分页对象的 long 类型，此处统一收敛为 Integer。
     */
    public PageVO(List<T> records, long total, long page, long size) {
        this.records = records == null ? Collections.emptyList() : records;
        this.total = (int) total;
        this.page = (int) page;
        this.size = (int) size;
    }

    /** 静态工厂：Controller 层直接由分页查询结果构造响应体 */
    public static <T> PageVO<T> of(List<T> records, long total, long page, long size) {
        return new PageVO<>(records, total, page, size);
    }
}
