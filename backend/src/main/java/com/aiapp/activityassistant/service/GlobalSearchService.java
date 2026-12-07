package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.vo.GlobalSearchVO;

/**
 * 业务接口：全局搜索。
 *
 * <p>跨活动、报名问卷、任务分工与定时提醒做全文检索，
 * 只返回当前登录用户有权访问的数据；支持按模块筛选与分页。</p>
 */
public interface GlobalSearchService {

    /**
     * 按关键词搜索当前用户可见的业务数据。
     *
     * @param keyword   用户输入的关键词，为空时返回空结果
     * @param type      模块筛选：all / activity / questionnaire / task / reminder，非法值按 all 处理
     * @param pageQuery 分页参数；全部模式下每组返回固定预览条数
     * @return 按模块分组的聚合结果
     */
    GlobalSearchVO search(String keyword, String type, PageQuery pageQuery);
}
