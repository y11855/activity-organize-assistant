package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.entity.Message;
import com.aiapp.activityassistant.vo.MessageVO;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

/**
 * 业务接口：站内消息领域的能力定义。
 *
 * <p>消息按类型区分活动参与、任务分配、活动讨论与管理通知，未读状态用于前端红点与未读数。
 * 讨论类通知额外做去重：同一活动只保留一条未读提醒，避免群聊刷屏。</p>
 */
public interface MessageService extends IService<Message> {

    /**
     * 发送系统类型的站内消息，保留给不关心类型的调用方。
     */
    void send(Long userId, String title, String content, Long activityId);

    /**
     * 发送指定类型的站内消息。
     *
     * @param type 消息类型，为空时按系统通知处理
     */
    void send(Long userId, String title, String content, Long activityId, MessageType type);

    /**
     * 发送活动讨论未读提醒。
     * 同一活动已存在未读讨论通知时不重复发送，避免一条聊天消息刷一条通知。
     * 用户读完后再有新消息，才会生成下一条提醒。
     */
    void sendDiscussionNotice(Long userId, Long activityId, String activityTitle,
                              String senderName, String content);

    /**
     * 我的消息列表（新到旧）。
     */
    List<MessageVO> listMine();

    /**
     * 我的未读消息数。
     */
    long unreadCount();

    /**
     * 标记单条已读（仅本人消息）。
     *
     * @throws com.aiapp.activityassistant.common.exception.BusinessException 消息不存在或不属于当前用户时抛出
     */
    void markRead(Long id);

    /**
     * 全部标记已读。
     */
    void markAllRead();
}
