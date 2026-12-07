package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.vo.ChatMessageVO;

import java.util.List;

/**
 * 业务接口：活动群聊领域的能力定义。
 *
 * <p>群聊按活动隔离，只有活动创建人与参与成员可读写；历史消息按时间正序返回，
 * 实时推送走长连接，接口本身只负责持久化与权限校验。</p>
 */
public interface ChatService {

    /**
     * 拉取活动最近的聊天记录，按时间正序。
     *
     * @param limit 返回条数上限，超过服务端阈值时会被收敛
     */
    List<ChatMessageVO> list(Long activityId, int limit);

    /**
     * 发送消息并落库。
     *
     * <p>落库后给其他成员补一条讨论未读提醒，同活动已有未读提醒时不重复发送。</p>
     *
     * @return 已落库的消息视图
     */
    ChatMessageVO send(Long activityId, String content);
}
