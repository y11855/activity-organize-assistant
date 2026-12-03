-- 站内消息增加类型字段，用于区分活动参与、讨论、任务等通知
ALTER TABLE message
    ADD COLUMN msg_type VARCHAR(32) NOT NULL DEFAULT 'system'
        COMMENT '消息类型：activity_joined/discussion/task_assigned/reminder/file_upload/activity_feedback/system'
        AFTER title;

-- 按现有标题回填历史消息类型，保证老数据也能正确展示标签
UPDATE message SET msg_type = 'task_assigned' WHERE title LIKE '%任务%';
UPDATE message SET msg_type = 'activity_feedback' WHERE title LIKE '%活动反馈%';
UPDATE message SET msg_type = 'file_upload' WHERE title LIKE '%文件%';
UPDATE message SET msg_type = 'reminder' WHERE msg_type = 'system' AND title LIKE '%提醒%';

-- 讨论消息去重查询会按「用户 + 活动 + 类型 + 未读」过滤，补充联合索引
ALTER TABLE message
    ADD INDEX idx_message_unread_type (user_id, activity_id, msg_type, read_status);
