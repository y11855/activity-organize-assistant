package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.entity.Message;
import com.aiapp.activityassistant.mapper.MessageMapper;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.vo.MessageVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 业务实现：站内消息领域的具体逻辑（发送、列表、未读数与已读标记）。
 */
@Service
public class MessageServiceImpl extends ServiceImpl<MessageMapper, Message> implements MessageService {

    /**
     * 发送系统类型消息，等价于指定 {@code MessageType.SYSTEM}。
     */
    @Override
    public void send(Long userId, String title, String content, Long activityId) {
        send(userId, title, content, activityId, MessageType.SYSTEM);
    }

    /**
     * 发送指定类型消息，消息初始为未读。
     */
    @Override
    public void send(Long userId, String title, String content, Long activityId, MessageType type) {
        Message message = new Message();
        message.setUserId(userId);
        message.setTitle(title);
        message.setMsgType((type == null ? MessageType.SYSTEM : type).getCode());
        message.setContent(content);
        message.setActivityId(activityId);
        message.setReadStatus(0);
        save(message);
    }

    /**
     * 发送活动讨论提醒，同一活动存在未读提醒时直接跳过。
     *
     * <p>通知正文压缩为单行并截断 120 字，保证列表页排版稳定。</p>
     */
    @Override
    public void sendDiscussionNotice(Long userId, Long activityId, String activityTitle,
                                     String senderName, String content) {
        // 同一活动只保留一条未读讨论提醒，避免群聊刷屏
        long unread = count(new LambdaQueryWrapper<Message>()
                .eq(Message::getUserId, userId)
                .eq(Message::getActivityId, activityId)
                .eq(Message::getMsgType, MessageType.DISCUSSION.getCode())
                .eq(Message::getReadStatus, 0));
        if (unread > 0) {
            return;
        }
        // 通知内容保持纯文本：去掉换行并截断，前端直接展示，不拼接任何 HTML 标签
        String preview = content == null ? "" : content.replaceAll("\\s+", " ").trim();
        if (preview.length() > 120) {
            preview = preview.substring(0, 120) + "...";
        }
        String title = "活动讨论有新消息：" + activityTitle;
        send(userId, title, senderName + "：" + preview, activityId, MessageType.DISCUSSION);
    }

    /**
     * 查询当前用户的消息列表，新消息在前，并回填类型标签供前端展示。
     */
    @Override
    public List<MessageVO> listMine() {
        return list(new LambdaQueryWrapper<Message>()
                .eq(Message::getUserId, UserContext.getCurrentUserId())
                .orderByDesc(Message::getCreateTime)).stream().map(m -> {
                    MessageVO vo = new MessageVO();
                    vo.setId(m.getId());
                    vo.setUserId(m.getUserId());
                    vo.setTitle(m.getTitle());
                    vo.setMsgType(m.getMsgType());
                    vo.setTypeLabel(MessageType.labelOf(m.getMsgType()));
                    vo.setContent(m.getContent());
                    vo.setActivityId(m.getActivityId());
                    vo.setReadStatus(m.getReadStatus());
                    vo.setCreateTime(m.getCreateTime());
                    return vo;
                }).toList();
    }

    /**
     * 统计当前用户的未读消息数（前端红点）。
     */
    @Override
    public long unreadCount() {
        return count(new LambdaQueryWrapper<Message>()
                .eq(Message::getUserId, UserContext.getCurrentUserId())
                .eq(Message::getReadStatus, 0));
    }

    /**
     * 标记单条消息已读，只允许操作本人消息。
     */
    @Override
    public void markRead(Long id) {
        Message message = getById(id);
        if (message == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 只能操作自己的消息
        if (!message.getUserId().equals(UserContext.getCurrentUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN);
        }
        message.setReadStatus(1);
        updateById(message);
    }

    /**
     * 把当前用户的全部未读消息标记为已读，单条 SQL 批量更新。
     */
    @Override
    public void markAllRead() {
        update(new LambdaUpdateWrapper<Message>()
                .eq(Message::getUserId, UserContext.getCurrentUserId())
                .eq(Message::getReadStatus, 0)
                .set(Message::getReadStatus, 1));
    }
}
