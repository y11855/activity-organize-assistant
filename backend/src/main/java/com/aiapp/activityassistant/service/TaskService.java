package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.dto.TaskAssignDTO;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.vo.MyTaskVO;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

/**
 * 业务接口：任务分工领域的能力定义。
 *
 * 任务是活动发布阶段从 AI 草稿落库的产物，状态为待开始、进行中、已完成。
 * 任务按负责人做数据隔离，普通成员只能看到分配给自己的任务。
 */
public interface TaskService extends IService<TaskAssignment> {

    /**
     * 派发任务。
     *
     * 派发即建立「活动 + 负责人 + 交付要求」的对应关系，负责人在任务中心可见。
     */
    Long assign(TaskAssignDTO dto);

    /**
     * 批量派发任务。
     */
    void batchAssign(Long activityId, List<TaskAssignDTO> tasks);

    /**
     * 完成任务（仅任务负责人本人；未指定负责人时仅活动创建人）。
     *
     * @throws com.aiapp.activityassistant.common.exception.BusinessException 非本人操作或任务不存在时抛出
     */
    void complete(Long id);

    /**
     * 分页查询我的任务（仅当前用户被分配的任务，权限隔离）。
     *
     * @param status 可选状态过滤
     */
    PageVO<MyTaskVO> listMine(Integer status, PageQuery query);

    /**
     * 获取活动下的任务列表。
     */
    List<TaskAssignment> listByActivity(Long activityId);

    /**
     * 推导任务的展示状态：未完成且已过截止时间的任务视为已逾期（3）。
     *
     * 数据库没有独立的逾期状态，未完成的过期任务仍保存为待开始/进行中，
     * 「我的任务」与活动详情都要经过这里换算，保证两处口径一致。
     */
    int resolveDisplayStatus(TaskAssignment task);

    /**
     * 扫描并提醒即将到期的任务：未完成且距离截止不足 1 小时的任务，
     * 给负责人发送站内提醒（每条任务只提醒一次，由 deadline_reminded 标记去重）。
     *
     * @return 本轮提醒的任务数量
     */
    int remindUpcomingDeadlines();
}
