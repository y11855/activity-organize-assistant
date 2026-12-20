-- ======================================================================
-- 升级脚本：聊天消息持久化（Redis 缓冲 + 定时批量落库）
-- 日期：2026-12-17
--
-- 说明：
--   1. 新库直接执行 init.sql 即可，本脚本用于已有数据库升级；
--   2. 消息发送时先写入 Redis 的最近消息缓存与待入库缓冲，
--      由 ChatMessagePersistScheduler 每 5 秒批量写入本表；
--   3. 主键为发送时生成的雪花 ID，重复写入由 INSERT IGNORE 自动忽略。
-- ======================================================================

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
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '聊天消息';
