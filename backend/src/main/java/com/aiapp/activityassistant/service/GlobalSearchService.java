package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.vo.GlobalSearchVO;

/**
 * 业务接口：全局搜索。
 *
 * <p>跨活动、报名问卷、任务分工与定时提醒做关键词检索，
 * 只返回当前登录用户有权访问的数据。</p>
 */
public interface GlobalSearchService {

    /**
     * 按关键词搜索当前用户可见的业务数据。
     *
     * @param keyword 用户输入的关键词，为空时返回空结果
     * @param limit   每个模块最多返回的条数，为空时取默认值
     * @return 按模块分组的聚合结果
     */
    GlobalSearchVO search(String keyword, Integer limit);
}
