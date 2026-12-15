package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.entity.Message;
import com.aiapp.activityassistant.mapper.MessageMapper;
import com.aiapp.activityassistant.vo.MessageVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：站内消息发送、讨论提醒去重、已读权限与未读统计。
 */
@ExtendWith(MockitoExtension.class)
class MessageServiceImplTest {

    @Mock
    private MessageMapper messageMapper;

    private MessageServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new MessageServiceImpl();
        ReflectionTestUtils.setField(service, "baseMapper", messageMapper);
        // 初始化 MyBatis-Plus 的实体列缓存，让 LambdaUpdateWrapper 在纯单元测试中可用
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), Message.class);
        UserContext.setCurrentUser(1L, List.of("member"), List.of("message:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("不指定类型时发送系统消息，初始未读")
    void sendDefaultsToSystemType() {
        service.send(2L, "标题", "内容", 10L);

        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(messageMapper).insert(captor.capture());
        Message message = captor.getValue();
        assertEquals(2L, message.getUserId());
        assertEquals("标题", message.getTitle());
        assertEquals("内容", message.getContent());
        assertEquals(MessageType.SYSTEM.getCode(), message.getMsgType());
        assertEquals(0, message.getReadStatus());
        assertEquals(10L, message.getActivityId());
    }

    @Test
    @DisplayName("指定消息类型时写入对应编码")
    void sendWritesExplicitType() {
        service.send(2L, "任务", "内容", 10L, MessageType.TASK_ASSIGNED);

        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(messageMapper).insert(captor.capture());
        assertEquals(MessageType.TASK_ASSIGNED.getCode(), captor.getValue().getMsgType());
    }

    @Test
    @DisplayName("同一活动已有未读讨论提醒时不重复发送")
    void discussionNoticeSkipsWhenUnreadExists() {
        when(messageMapper.selectCount(any())).thenReturn(1L);

        service.sendDiscussionNotice(2L, 10L, "活动", "张三", "新消息");

        verify(messageMapper, never()).insert(any(Message.class));
    }

    @Test
    @DisplayName("讨论提醒会压缩空白并截断超长内容")
    void discussionNoticeTruncatesAndSends() {
        when(messageMapper.selectCount(any())).thenReturn(0L);
        String longContent = "第一行\n" + "很长内容".repeat(40);

        service.sendDiscussionNotice(2L, 10L, "元旦晚会", "张三", longContent);

        ArgumentCaptor<Message> captor = ArgumentCaptor.forClass(Message.class);
        verify(messageMapper).insert(captor.capture());
        Message message = captor.getValue();
        assertEquals(MessageType.DISCUSSION.getCode(), message.getMsgType());
        assertEquals("活动讨论有新消息：元旦晚会", message.getTitle());
        assertTrue(message.getContent().startsWith("张三："));
        assertTrue(message.getContent().endsWith("..."));
        assertTrue(message.getContent().length() < longContent.length());
        assertEquals(0, message.getReadStatus());
    }

    @Test
    @DisplayName("消息列表按当前用户查询并回填类型标签")
    void listMineMapsTypeLabel() {
        Message message = message(5L, 1L, 0);
        message.setMsgType(MessageType.REMINDER.getCode());
        when(messageMapper.selectList(any())).thenReturn(List.of(message));

        List<MessageVO> list = service.listMine();

        assertEquals(1, list.size());
        assertEquals(MessageType.labelOf(MessageType.REMINDER.getCode()), list.get(0).getTypeLabel());
        assertEquals(5L, list.get(0).getId());
    }

    @Test
    @DisplayName("未读消息数委托 Mapper 统计")
    void unreadCountDelegatesToMapper() {
        when(messageMapper.selectCount(any())).thenReturn(3L);

        assertEquals(3L, service.unreadCount());
    }

    @Test
    @DisplayName("标记已读：不存在抛 NOT_FOUND，非本人抛 FORBIDDEN，本人更新为已读")
    void markReadChecksExistenceAndOwnership() {
        when(messageMapper.selectById(99L)).thenReturn(null);
        BusinessException notFound = assertThrows(BusinessException.class,
                () -> service.markRead(99L));
        assertEquals(ResultCode.NOT_FOUND.getCode(), notFound.getCode());

        Message other = message(6L, 2L, 0);
        when(messageMapper.selectById(6L)).thenReturn(other);
        BusinessException forbidden = assertThrows(BusinessException.class,
                () -> service.markRead(6L));
        assertEquals(ResultCode.FORBIDDEN.getCode(), forbidden.getCode());

        Message mine = message(5L, 1L, 0);
        when(messageMapper.selectById(5L)).thenReturn(mine);
        service.markRead(5L);
        assertEquals(1, mine.getReadStatus());
        verify(messageMapper).updateById(mine);
    }

    @Test
    @DisplayName("全部已读使用单条批量更新")
    void markAllReadUsesBulkUpdate() {
        service.markAllRead();

        verify(messageMapper).update(isNull(), any());
    }

    private Message message(Long id, Long userId, int readStatus) {
        Message message = new Message();
        message.setId(id);
        message.setUserId(userId);
        message.setTitle("测试消息");
        message.setContent("消息内容");
        message.setMsgType(MessageType.SYSTEM.getCode());
        message.setReadStatus(readStatus);
        return message;
    }
}
