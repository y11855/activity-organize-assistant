package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.dto.ActivityEventLogSaveDTO;
import com.aiapp.activityassistant.vo.ActivityEventLogVO;

import java.util.List;

/**
 * 业务接口：活动事件日志领域的能力定义。
 *
 * <p>事件日志用于记录活动执行过程中的关键节点（如场地确认、物资到货、临时变更），
 * 属于活动详情的一部分，参与成员均可查看，但只有创建人或管理角色可增删。</p>
 */
public interface ActivityEventLogService {

    /**
     * 记录一条事件（仅活动创建人）。
     *
     * <p>未传入发生时间时按当前时间补齐。</p>
     *
     * @return 新建事件的 ID
     */
    Long add(Long activityId, ActivityEventLogSaveDTO dto);

    /**
     * 活动事件列表（按发生时间倒序），可按事件类型过滤。
     */
    List<ActivityEventLogVO> listByActivity(Long activityId, Integer eventType);

    /**
     * 删除一条事件（仅创建人）。
     *
     * @throws com.aiapp.activityassistant.common.exception.BusinessException 事件不存在或不属于该活动时抛出
     */
    void delete(Long activityId, Long id);
}
