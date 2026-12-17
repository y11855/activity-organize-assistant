package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.vo.ActivitySearchVO;

/**
 * 业务接口：活动全文搜索（Elasticsearch 索引维护与检索）。
 *
 * 只有已发布的活动才可被搜索到：发布时写入索引，取消或删除时移除索引。
 * 索引写入属于旁路能力，失败时不应阻塞活动主流程。
 */
public interface ActivitySearchService {

    /**
     * 按关键词搜索可报名活动（标题、介绍、描述、地点、标签）。
     *
     * <p>ES 正常时按 _score + sortId 稳定排序；query.searchAfter 非空时走
     * search_after 深分页，响应里的 searchAfter 是下一页游标。ES 异常时回退数据库模糊查询。</p>
     *
     * @param keyword 用户输入的关键词，为空时返回空列表
     */
    PageVO<ActivitySearchVO> search(String keyword, PageQuery query);

    /**
     * 写入或更新活动索引（活动发布、内容变更后调用）。
     */
    void index(Activity activity);

    /**
     * 删除活动索引（活动取消或记录删除后调用）。
     */
    void delete(Long activityId);

    /**
     * 全量重建索引（启动时调用，保证索引与数据库一致）。
     *
     * 重建过程先清空旧索引再批量写入，避免残留已删除活动的脏文档。
     *
     * @return 重建的文档数
     */
    int rebuild();
}
