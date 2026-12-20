package com.aiapp.activityassistant.mapper;

import com.aiapp.activityassistant.entity.ChatMessage;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * MyBatis-Plus Mapper：聊天消息表（chat_message）的数据访问接口。
 *
 * 消息先进入 Redis 缓冲，再由定时任务调用 {@link #insertBatch(List)} 批量落库；
 * 使用 INSERT IGNORE 保证失败重试时重复消息不会中断整批写入。
 */
@Mapper
public interface ChatMessageMapper extends BaseMapper<ChatMessage> {

    /**
     * 批量写入聊天消息，主键冲突的记录直接忽略。
     *
     * @param messages 待写入消息（同一活动或不同活动均可）
     * @return 实际写入的行数
     */
    @Insert("""
            <script>
            INSERT IGNORE INTO chat_message
                (id, activity_id, sender_id, sender_name, `type`, content, media_url, duration,
                 create_time, update_time, deleted)
            VALUES
            <foreach collection='list' item='m' separator=','>
                (#{m.id}, #{m.activityId}, #{m.senderId}, #{m.senderName}, #{m.type}, #{m.content},
                 #{m.mediaUrl}, #{m.duration}, #{m.createTime}, #{m.updateTime}, #{m.deleted})
            </foreach>
            </script>
            """)
    int insertBatch(@Param("list") List<ChatMessage> messages);
}
