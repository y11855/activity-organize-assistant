package com.aiapp.activityassistant.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 启动时确保聊天消息表存在，避免旧库缺少 chat_message 时批量落库持续失败。
 *
 * 聊天消息先写入 Redis 再由定时任务批量落库，表不存在会导致每轮落库失败并回滚队列；
 * 这里用 CREATE TABLE IF NOT EXISTS 幂等补齐，已存在时不会产生任何变更。
 * 生产环境若数据库账号没有 DDL 权限，则记录告警，由 DBA 执行
 * db/upgrade-2026-12-17-chat-message.sql。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ChatMessageTableInitializer implements ApplicationRunner {

    /** 与 db/init.sql、db/upgrade-2026-12-17-chat-message.sql 保持一致 */
    private static final String DDL = """
            CREATE TABLE IF NOT EXISTS `chat_message` (
              `id`          BIGINT       NOT NULL COMMENT '主键（雪花 ID，发送时生成）',
              `activity_id` BIGINT       NOT NULL COMMENT '活动 ID',
              `sender_id`   BIGINT       NOT NULL COMMENT '发送人 ID',
              `sender_name` VARCHAR(64)  NOT NULL COMMENT '发送人昵称快照',
              `type`        VARCHAR(16)  NOT NULL DEFAULT 'text' COMMENT '消息类型: text/image/voice',
              `content`     VARCHAR(500) NULL COMMENT '文本内容；媒体消息可作为补充说明',
              `media_url`   VARCHAR(512) NULL COMMENT '图片或语音访问地址',
              `duration`    INT          NULL COMMENT '语音时长（秒）',
              `create_time` DATETIME     NULL COMMENT '发送时间',
              `update_time` DATETIME     NULL COMMENT '更新时间',
              `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
              PRIMARY KEY (`id`),
              KEY `idx_chat_activity_time` (`activity_id`, `create_time`)
            ) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '聊天消息'
            """;

    private final JdbcTemplate jdbcTemplate;

    /**
     * 应用启动后执行建表语句；失败只告警，不影响应用启动与其他功能。
     */
    @Override
    public void run(ApplicationArguments args) {
        try {
            jdbcTemplate.execute(DDL);
            log.info("[聊天] chat_message 表已就绪");
        } catch (Exception e) {
            log.warn("[聊天] chat_message 表初始化失败，请手动执行 db/upgrade-2026-12-17-chat-message.sql：{}",
                    e.getMessage());
        }
    }
}
