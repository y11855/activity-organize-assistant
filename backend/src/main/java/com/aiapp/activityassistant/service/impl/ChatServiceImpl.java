package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ChatMessage;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ChatMessageMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.ChatService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

/**
 * 业务实现：活动群聊领域的具体逻辑（权限校验、消息落库与历史查询）。
 * 实时推送由 {@code ChatSocketHandler} 负责，本类只处理持久化与权限校验。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatServiceImpl implements ChatService {

    /** 单次最多拉取条数，防止前端传大数拖库 */
    private static final int MAX_LIMIT = 100;

    private final ChatMessageMapper chatMessageMapper;
    private final ActivityService activityService;
    private final UserService userService;
    private final MessageService messageService;

    /**
     * 拉取活动最近的聊天记录，按时间正序返回。
     *
     * <p>入库查询按时间倒序取最近 N 条（便于命中索引），返回前再翻正。</p>
     */
    @Override
    public List<ChatMessageVO> list(Long activityId, int limit) {
        // 创建人 / 参与成员 / 有管理权限的人才能看聊天记录
        activityService.checkAccess(activityId);

        int size = Math.min(Math.max(limit, 1), MAX_LIMIT);
        List<ChatMessage> messages = chatMessageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                .eq(ChatMessage::getActivityId, activityId)
                .orderByDesc(ChatMessage::getCreateTime)
                .last("LIMIT " + size));
        // 查询按时间倒序取最近 N 条，返回前翻正，保证页面从上到下是时间正序
        Collections.reverse(messages);
        return messages.stream().map(this::toVO).toList();
    }

    /**
     * 发送群聊消息并落库。
     *
     * <p>落库成功后再补未读提醒：提醒失败只告警，不影响消息本身发送结果。</p>
     */
    @Override
    public ChatMessageVO send(Long activityId, String content) {
        activityService.checkAccess(activityId);

        Long userId = UserContext.getCurrentUserId();
        User user = userService.getById(userId);

        ChatMessage message = new ChatMessage();
        message.setActivityId(activityId);
        message.setSenderId(userId);
        message.setSenderName(user.getNickname() == null || user.getNickname().isBlank()
                ? user.getUsername() : user.getNickname());
        message.setContent(content);
        chatMessageMapper.insert(message);
        // 讨论消息落库后，给未读的其他成员补一条站内提醒
        notifyUnreadMembers(activityId, userId, message.getSenderName(), content);
        return toVO(message);
    }

    /**
     * 给活动内其他成员发送讨论未读提醒。
     * 发送人不需要提醒；同一活动已有未读讨论提醒时由 MessageService 去重。
     */
    private void notifyUnreadMembers(Long activityId, Long senderId, String senderName, String content) {
        Activity activity = activityService.getById(activityId);
        if (activity == null) {
            return;
        }
        String activityTitle = activity.getTitle() == null ? "活动" : activity.getTitle();
        for (Long memberId : activityService.listMemberIds(activityId)) {
            if (memberId == null || memberId.equals(senderId)) {
                continue;
            }
            try {
                messageService.sendDiscussionNotice(memberId, activityId, activityTitle, senderName, content);
            } catch (Exception e) {
                log.warn("[讨论] 未读提醒发送失败, activityId={}, userId={}", activityId, memberId, e);
            }
        }
    }

    private ChatMessageVO toVO(ChatMessage message) {
        ChatMessageVO vo = new ChatMessageVO();
        BeanUtils.copyProperties(message, vo);
        return vo;
    }
}
