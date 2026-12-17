-- ======================================================================
-- 社团/班级活动组织 AI 助手 - 数据库初始化
-- 可直接在 Navicat 中打开并执行，或用 mysql 命令行导入
-- 字符集：utf8mb4；存储引擎：InnoDB
-- ======================================================================

CREATE DATABASE IF NOT EXISTS `activity_assistant`
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_unicode_ci;

USE `activity_assistant`;

SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

-- ----------------------------------------------------------------------
-- 用户表
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `user`;
CREATE TABLE `user` (
  `id`          BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `username`    VARCHAR(64)  NOT NULL COMMENT '用户名（登录名）',
  `password`    VARCHAR(128) NOT NULL COMMENT '密码（BCrypt 加密）',
  `nickname`    VARCHAR(64)  NULL COMMENT '昵称',
  `email`       VARCHAR(120) NULL COMMENT '邮箱（用于验证码登录）',
  `status`      TINYINT      NOT NULL DEFAULT 1 COMMENT '账号状态: 1启用 0禁用',
  `create_time` DATETIME     NULL COMMENT '创建时间',
  `update_time` DATETIME     NULL COMMENT '更新时间',
  `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_username` (`username`),
  UNIQUE KEY `uk_email` (`email`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户';

-- ----------------------------------------------------------------------
-- RBAC：角色 / 权限 / 用户-角色 / 角色-权限
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `role`;
CREATE TABLE `role` (
  `id`          BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `code`        VARCHAR(32)  NOT NULL COMMENT '角色编码',
  `name`        VARCHAR(64)  NOT NULL COMMENT '角色名称',
  `description` VARCHAR(255) NULL COMMENT '角色说明',
  `builtin`     TINYINT      NOT NULL DEFAULT 0 COMMENT '是否内置角色: 0否 1是（不可删除、编码不可改）',
  `create_time` DATETIME     NULL COMMENT '创建时间',
  `update_time` DATETIME     NULL COMMENT '更新时间',
  `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_code` (`code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '角色';

DROP TABLE IF EXISTS `permission`;
CREATE TABLE `permission` (
  `id`          BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `code`        VARCHAR(64)  NOT NULL COMMENT '权限编码',
  `name`        VARCHAR(64)  NOT NULL COMMENT '权限名称',
  `group_name`  VARCHAR(32)  NOT NULL COMMENT '权限分组（后台展示用）',
  `sort`        INT          NOT NULL DEFAULT 0 COMMENT '排序',
  `create_time` DATETIME     NULL COMMENT '创建时间',
  `update_time` DATETIME     NULL COMMENT '更新时间',
  `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_code` (`code`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '权限';

DROP TABLE IF EXISTS `user_role`;
CREATE TABLE `user_role` (
  `user_id` BIGINT NOT NULL COMMENT '用户 ID',
  `role_id` BIGINT NOT NULL COMMENT '角色 ID',
  PRIMARY KEY (`user_id`, `role_id`),
  KEY `idx_role` (`role_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户-角色';

DROP TABLE IF EXISTS `role_permission`;
CREATE TABLE `role_permission` (
  `role_id`       BIGINT NOT NULL COMMENT '角色 ID',
  `permission_id` BIGINT NOT NULL COMMENT '权限 ID',
  PRIMARY KEY (`role_id`, `permission_id`),
  KEY `idx_permission` (`permission_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '角色-权限';

-- RBAC 种子数据：内置角色
INSERT INTO `role` (`id`, `code`, `name`, `description`, `builtin`, `create_time`, `update_time`, `deleted`) VALUES
(1, 'admin',   '系统管理员', '拥有全部权限，可管理用户与角色', 1, NOW(), NOW(), 0),
(2, 'leader',  '活动负责人', '可管理活动、任务、问卷与提醒', 1, NOW(), NOW(), 0),
(3, 'member',  '普通成员',   '可查看活动、任务、问卷与提醒', 1, NOW(), NOW(), 0);

-- RBAC 种子数据：权限（view=菜单/页面，manage=后台增删改）
INSERT INTO `permission` (`id`, `code`, `name`, `group_name`, `sort`, `create_time`, `update_time`, `deleted`) VALUES
(1, 'activity:view',        '我的活动', '活动管理', 10, NOW(), NOW(), 0),
(2, 'task:view',            '任务分工', '活动管理', 20, NOW(), NOW(), 0),
(3, 'questionnaire:view',   '报名问卷', '活动管理', 30, NOW(), NOW(), 0),
(4, 'reminder:view',        '定时提醒', '活动管理', 40, NOW(), NOW(), 0),
(5, 'system:user:view',     '用户管理', '系统管理', 10, NOW(), NOW(), 0),
(6, 'system:user:manage',   '用户管理操作', '系统管理', 20, NOW(), NOW(), 0),
(7, 'system:role:view',     '角色权限', '系统管理', 30, NOW(), NOW(), 0),
(8, 'system:role:manage',   '角色权限操作', '系统管理', 40, NOW(), NOW(), 0),
(9, 'activity:manage',      '活动管理操作', '活动管理', 15, NOW(), NOW(), 0),
(10, 'task:manage',         '任务分工操作', '活动管理', 25, NOW(), NOW(), 0),
(11, 'questionnaire:manage','报名问卷操作', '活动管理', 35, NOW(), NOW(), 0),
(12, 'reminder:manage',     '定时提醒操作', '活动管理', 45, NOW(), NOW(), 0),
(13, 'file:manage',         '活动文件管理', '活动管理', 50, NOW(), NOW(), 0),
(14, 'log:view',            '日志中心', '系统管理', 50, NOW(), NOW(), 0),
(15, 'log:manage',          '日志清理', '系统管理', 60, NOW(), NOW(), 0);

-- RBAC 种子数据：admin 全集；leader 业务查看 + 业务管理；member 仅业务查看
INSERT INTO `role_permission` (`role_id`, `permission_id`) VALUES
(1, 1), (1, 2), (1, 3), (1, 4), (1, 5), (1, 6), (1, 7), (1, 8),
(1, 9), (1, 10), (1, 11), (1, 12), (1, 13), (1, 14), (1, 15),
(2, 1), (2, 2), (2, 3), (2, 4),
(2, 9), (2, 10), (2, 11), (2, 12), (2, 13),
(3, 1), (3, 2), (3, 3), (3, 4);

-- ----------------------------------------------------------------------
-- 活动表（聚合根）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `activity`;
CREATE TABLE `activity` (
  `id`             BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `creator_id`     BIGINT       NOT NULL COMMENT '创建人 ID（数据归属/权限控制）',
  `title`          VARCHAR(128) NOT NULL COMMENT '活动标题',
  `description`    TEXT         NULL COMMENT '活动描述',
  `start_time`     DATETIME     NULL COMMENT '活动开始时间',
  `end_time`       DATETIME     NULL COMMENT '活动结束时间',
  `location`     VARCHAR(128) NULL COMMENT '活动地点',
  `expected_count` INT         NULL COMMENT '预计参与人数',
  `member_ids`     VARCHAR(512) NULL COMMENT '选择的成员ID（JSON数组）',
  `generate_options` VARCHAR(255) NULL COMMENT 'AI 生成项配置（JSON：tasks/materials/questionnaire/reminders）',
  `status`         TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0草稿 1策划中 2执行中 3已完成 4已取消 5待确认',
  `plan_content`   LONGTEXT     NULL COMMENT 'AI 生成的策划方案',
  `draft_content`  LONGTEXT     NULL COMMENT 'AI 生成的待确认草稿（JSON）',
  `draft_status`   TINYINT      NOT NULL DEFAULT 0 COMMENT '草稿状态: 0无 1待确认 2已确认发布',
  `review_content` LONGTEXT     NULL COMMENT 'AI 生成的复盘总结',
  -- 以下 5 列由实体 Activity 引入、原建表语句遗漏，容器化首次初始化会报 Unknown column
  `introduction`   TEXT         NULL COMMENT '活动简介（报名页展示）',
  `tag`            VARCHAR(32)  NULL COMMENT '活动标签',
  `tasks_notified` TINYINT      NOT NULL DEFAULT 0 COMMENT '任务通知是否已发送: 0未发 1已发',
  `feedback_notified` TINYINT   NOT NULL DEFAULT 0 COMMENT '反馈通知是否已发送: 0未发 1已发',
  `feedback_template_content` LONGTEXT NULL COMMENT 'AI 生成的反馈模板内容',
  `create_time`    DATETIME     NULL COMMENT '创建时间',
  `update_time`    DATETIME     NULL COMMENT '更新时间',
  `deleted`        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_creator` (`creator_id`),
  KEY `idx_status_time` (`status`, `start_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '活动';

-- ----------------------------------------------------------------------
-- 物料清单表（活动 1:N）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `material`;
CREATE TABLE `material` (
  `id`          BIGINT        NOT NULL COMMENT '主键（雪花 ID）',
  `activity_id` BIGINT        NOT NULL COMMENT '所属活动 ID',
  `name`        VARCHAR(64)   NOT NULL COMMENT '物料名称',
  `quantity`    INT           NULL COMMENT '数量',
  `unit`        VARCHAR(16)   NULL COMMENT '单位',
  `unit_price`  DECIMAL(10,2) NULL COMMENT '预估单价',
  `remark`      VARCHAR(255)  NULL COMMENT '备注',
  `create_time` DATETIME      NULL COMMENT '创建时间',
  `update_time` DATETIME      NULL COMMENT '更新时间',
  `deleted`     TINYINT       NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_activity` (`activity_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '物料清单';

-- ----------------------------------------------------------------------
-- 问卷表（活动 1:N）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `questionnaire`;
CREATE TABLE `questionnaire` (
  `id`          BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `activity_id` BIGINT       NOT NULL COMMENT '所属活动 ID',
  `type`        TINYINT      NOT NULL DEFAULT 1 COMMENT '问卷类型: 1报名问卷 2活动反馈问卷',
  `title`       VARCHAR(128) NOT NULL COMMENT '问卷标题',
  `description` VARCHAR(255) NULL COMMENT '问卷描述',
  `cover_image` VARCHAR(512) NULL COMMENT '封面图URL',
  `questions`   TEXT         NULL COMMENT '题目配置（JSON 数组）',
  `status`      TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0未发布 1已发布 2已截止',
  `create_time` DATETIME     NULL COMMENT '创建时间',
  `update_time` DATETIME     NULL COMMENT '更新时间',
  `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_activity` (`activity_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '报名问卷';

-- ----------------------------------------------------------------------
-- 问卷回答表（问卷 1:N，冗余 activity_id 便于按活动统计）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `questionnaire_response`;
CREATE TABLE `questionnaire_response` (
  `id`               BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `questionnaire_id` BIGINT       NOT NULL COMMENT '所属问卷 ID',
  `activity_id`      BIGINT       NOT NULL COMMENT '所属活动 ID（冗余，加速统计）',
  `respondent_id`    BIGINT       NULL COMMENT '填写人 ID',
  `respondent_name`  VARCHAR(64)  NULL COMMENT '填写人姓名',
  `answer`           TEXT         NULL COMMENT '回答内容（JSON）',
  `status`           TINYINT      NOT NULL DEFAULT 1 COMMENT '报名状态: 1已报名 2已取消',
  `submit_time`      DATETIME     NULL COMMENT '提交时间',
  `create_time`      DATETIME     NULL COMMENT '创建时间',
  `update_time`      DATETIME     NULL COMMENT '更新时间',
  `deleted`          TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_questionnaire` (`questionnaire_id`),
  KEY `idx_activity` (`activity_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '问卷回答（报名记录）';

-- ----------------------------------------------------------------------
-- 任务分工表（活动 1:N）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `task_assignment`;
CREATE TABLE `task_assignment` (
  `id`            BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `activity_id`   BIGINT       NOT NULL COMMENT '所属活动 ID',
  `title`         VARCHAR(128) NOT NULL COMMENT '任务标题',
  `description`   VARCHAR(255) NULL COMMENT '任务描述',
  `assignee_id`   BIGINT       NULL COMMENT '负责人 ID',
  `assignee_name` VARCHAR(64)  NULL COMMENT '负责人姓名',
  `deadline`      DATETIME     NULL COMMENT '截止时间',
  `status`        TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0待开始 1进行中 2已完成 3已逾期',
  `deadline_reminded` TINYINT  NOT NULL DEFAULT 0 COMMENT '截止前1小时是否已提醒: 0否 1是',
  `create_time`   DATETIME     NULL COMMENT '创建时间',
  `update_time`  DATETIME     NULL COMMENT '更新时间',
  `deleted`       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_activity` (`activity_id`),
  KEY `idx_assignee_status` (`assignee_id`, `status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '任务分工';

-- ----------------------------------------------------------------------
-- 定时提醒表（活动 1:N）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `reminder`;
CREATE TABLE `reminder` (
  `id`              BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `activity_id`     BIGINT       NOT NULL COMMENT '所属活动 ID',
  `title`           VARCHAR(128) NOT NULL COMMENT '提醒标题',
  `content`         VARCHAR(512) NULL COMMENT '提醒内容',
  `target_user_id`  BIGINT       NULL COMMENT '目标用户 ID',
  `target_user_name` VARCHAR(64)  NULL COMMENT '目标用户姓名',
  `trigger_time`    DATETIME     NOT NULL COMMENT '触发时间',
  `status`          TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0待触发 1已发送 2已取消 3发送失败',
  `idempotent_key`  VARCHAR(64)  NOT NULL COMMENT '幂等键，避免重复发送',
  `retry_count`     INT          NOT NULL DEFAULT 0 COMMENT '已重试次数',
  `create_time`     DATETIME     NULL COMMENT '创建时间',
  `update_time`     DATETIME     NULL COMMENT '更新时间',
  `deleted`         TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_status_trigger` (`status`, `trigger_time`),
  KEY `idx_activity` (`activity_id`),
  UNIQUE KEY `uk_idempotent` (`idempotent_key`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '定时提醒';

-- ----------------------------------------------------------------------
-- 站内消息表
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `message`;
CREATE TABLE `message` (
  `id`          BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `user_id`     BIGINT       NOT NULL COMMENT '接收人 ID',
  `title`       VARCHAR(128) NOT NULL COMMENT '消息标题',
  `msg_type`    VARCHAR(32)  NOT NULL DEFAULT 'system' COMMENT '消息类型: activity_joined/discussion/task_assigned/reminder/file_upload/activity_feedback/system',
  `content`     TEXT         NULL COMMENT '消息内容',
  `activity_id` BIGINT       NULL COMMENT '关联活动 ID',
  `read_status` TINYINT      NOT NULL DEFAULT 0 COMMENT '0未读 1已读',
  `create_time` DATETIME     NULL COMMENT '创建时间',
  `update_time` DATETIME     NULL COMMENT '更新时间',
  `deleted`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_user_read` (`user_id`, `read_status`),
  KEY `idx_message_unread_type` (`user_id`, `activity_id`, `msg_type`, `read_status`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '站内消息';

-- ----------------------------------------------------------------------
-- 聊天消息表（发送时先进 Redis 缓冲，定时任务批量落库，作为持久化历史）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `chat_message`;
CREATE TABLE `chat_message` (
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

-- ----------------------------------------------------------------------
-- 活动资料文件表（活动 1:N，参与者上传的策划书 / PPT / 小票照片等）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `activity_file`;
CREATE TABLE `activity_file` (
  `id`           BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `activity_id`  BIGINT       NOT NULL COMMENT '所属活动 ID',
  `uploader_id`  BIGINT       NOT NULL COMMENT '上传人 ID',
  `name`         VARCHAR(255) NOT NULL COMMENT '原始文件名',
  `description`  VARCHAR(500) NULL COMMENT '文件说明',
  `ext`          VARCHAR(32)  NULL COMMENT '扩展名（小写）',
  `size`         BIGINT       NOT NULL COMMENT '文件大小（字节）',
  `sha256`       CHAR(64)     NULL COMMENT '文件整体 SHA-256（校验 / ETag）',
  `storage_path` VARCHAR(512) NOT NULL COMMENT '相对上传根目录的存储路径',
  `create_time`  DATETIME     NULL COMMENT '创建时间',
  `update_time`  DATETIME     NULL COMMENT '更新时间',
  `deleted`      TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_activity` (`activity_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '活动资料文件';

-- ----------------------------------------------------------------------
-- 工具调用日志表（幂等 + 重试追踪；同一幂等键可能有多条不同状态记录，故用普通索引）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `tool_call_log`;
CREATE TABLE `tool_call_log` (
  `id`             BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `activity_id`    BIGINT       NULL COMMENT '关联活动 ID',
  `tool_name`      VARCHAR(32)  NOT NULL COMMENT '工具名称: calendar/form/message',
  `idempotent_key` VARCHAR(64)  NOT NULL COMMENT '幂等键',
  `params`         TEXT         NULL COMMENT '调用参数（JSON）',
  `result`         TEXT         NULL COMMENT '调用结果（JSON）',
  `status`         TINYINT      NOT NULL DEFAULT 0 COMMENT '状态: 0进行中 1成功 2失败',
  `retry_count`    INT          NOT NULL DEFAULT 0 COMMENT '已重试次数',
  `error_message` VARCHAR(512) NULL COMMENT '失败原因',
  `create_time`    DATETIME     NULL COMMENT '创建时间',
  `update_time`    DATETIME     NULL COMMENT '更新时间',
  `deleted`        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_idempotent_status` (`idempotent_key`, `status`),
  KEY `idx_activity` (`activity_id`),
  KEY `idx_status_create` (`status`, `create_time`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '工具调用日志';

-- ----------------------------------------------------------------------
-- 活动事件日志表（活动 1:N，AI 复盘的输入）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `activity_event_log`;
CREATE TABLE `activity_event_log` (
  `id`          BIGINT   NOT NULL COMMENT '主键（雪花 ID）',
  `activity_id` BIGINT   NOT NULL COMMENT '活动 ID',
  `event_type`  TINYINT  NOT NULL DEFAULT 1 COMMENT '事件类型: 1普通事件 2关键节点 3问题 4亮点',
  `content`     TEXT     NOT NULL COMMENT '事件内容',
  `occurred_at` DATETIME NOT NULL COMMENT '发生时间',
  `recorder_id` BIGINT   NULL COMMENT '记录人 ID',
  `create_time` DATETIME NULL COMMENT '创建时间',
  `update_time` DATETIME NULL COMMENT '更新时间',
  `deleted`     TINYINT  NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_activity_time` (`activity_id`, `occurred_at`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '活动事件日志';

-- ----------------------------------------------------------------------
-- 问卷点赞表（取消点赞为物理删除，故无逻辑删除字段）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `questionnaire_like`;
CREATE TABLE `questionnaire_like` (
  `id`               BIGINT   NOT NULL COMMENT '主键（雪花 ID）',
  `questionnaire_id` BIGINT   NOT NULL COMMENT '被点赞的问卷 ID',
  `activity_id`      BIGINT   NOT NULL COMMENT '所属活动 ID（冗余，推荐时按活动标签聚合）',
  `user_id`          BIGINT   NOT NULL COMMENT '点赞用户 ID',
  `create_time`      DATETIME NULL COMMENT '点赞时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_questionnaire_user` (`questionnaire_id`, `user_id`),
  KEY `idx_user` (`user_id`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '问卷点赞';

-- ----------------------------------------------------------------------
-- 用户兴趣得分表（Flink 作业消费 Kafka 行为流实时写入，后端只读）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `user_recommendation`;
CREATE TABLE `user_recommendation` (
  `id`          BIGINT        NOT NULL AUTO_INCREMENT COMMENT '自增主键',
  `user_id`     BIGINT        NOT NULL COMMENT '用户 ID',
  `tag`         VARCHAR(32)   NOT NULL COMMENT '活动属性标签',
  `score`       DECIMAL(12,2) NOT NULL DEFAULT 0 COMMENT '兴趣得分（停留时长 + 点赞加权）',
  `update_time` DATETIME      NULL COMMENT '最近更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_user_tag` (`user_id`, `tag`),
  KEY `idx_user_score` (`user_id`, `score`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '用户兴趣得分（推荐依据）';

-- ----------------------------------------------------------------------
-- 系统日志表（操作 / 登录 / 接口 / 异常 / 审计，由 LogInterceptor 异步写入）
-- ----------------------------------------------------------------------
DROP TABLE IF EXISTS `sys_log`;
CREATE TABLE `sys_log` (
  `id`             BIGINT       NOT NULL COMMENT '主键（雪花 ID）',
  `log_type`       VARCHAR(16)  NOT NULL COMMENT '日志类型: operation操作 login登录 api接口 exception异常 audit审计',
  `module`         VARCHAR(32)  NULL COMMENT '业务模块中文名（按请求路径首段映射）',
  `operation`      VARCHAR(128) NULL COMMENT '操作描述（接口方法名）',
  `method`         VARCHAR(8)   NULL COMMENT 'HTTP 请求方法',
  `request_uri`    VARCHAR(512) NULL COMMENT '请求路径',
  `request_params` TEXT         NULL COMMENT '请求参数（已脱敏，截断 2000 字）',
  `response_body`  TEXT         NULL COMMENT '响应内容（截断 2000 字）',
  `user_id`        BIGINT       NULL COMMENT '操作人 ID（未登录为空）',
  `user_name`      VARCHAR(64)  NULL COMMENT '操作人用户名',
  `ip`             VARCHAR(64)  NULL COMMENT '客户端 IP',
  `client`         VARCHAR(255) NULL COMMENT '客户端 User-Agent',
  `status_code`    INT          NULL COMMENT 'HTTP 状态码',
  `duration`       BIGINT       NULL COMMENT '耗时（毫秒）',
  `success`        TINYINT      NOT NULL DEFAULT 1 COMMENT '是否成功: 1是 0否',
  `error_msg`      TEXT         NULL COMMENT '异常信息',
  `create_time`    DATETIME     NULL COMMENT '创建时间',
  `update_time`    DATETIME     NULL COMMENT '更新时间',
  `deleted`        TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0正常 1已删除',
  PRIMARY KEY (`id`),
  KEY `idx_type_time` (`log_type`, `create_time`),
  KEY `idx_create_time` (`create_time`),
  KEY `idx_user` (`user_id`),
  KEY `idx_module` (`module`)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '系统日志';

-- ----------------------------------------------------------------------
-- 初始化数据：默认管理员（admin / 123456，BCrypt 加密）
-- 固定 ID = 1，与 UserContext 未登录时的默认用户保持一致
-- ----------------------------------------------------------------------
INSERT INTO `user` (`id`, `username`, `password`, `nickname`, `status`, `create_time`, `update_time`, `deleted`)
VALUES (1, 'admin', '$2a$10$2GpwFmBnAa9WCxIvp0otQesHl39jYCAMG9YlYiuAezvH7R./dsw8a',
        '系统管理员', 1, NOW(), NOW(), 0);

-- 测试用户（密码均为 123456）；id 2/3/4 与 task_assignment 演示数据中的 assignee_id 对齐
INSERT INTO `user` (`id`, `username`, `password`, `nickname`, `status`, `create_time`, `update_time`, `deleted`) VALUES
(2, 'zhangsan', '$2a$10$2GpwFmBnAa9WCxIvp0otQesHl39jYCAMG9YlYiuAezvH7R./dsw8a', '张三', 1, NOW(), NOW(), 0),
(3, 'lisi',     '$2a$10$2GpwFmBnAa9WCxIvp0otQesHl39jYCAMG9YlYiuAezvH7R./dsw8a', '李四', 1, NOW(), NOW(), 0),
(4, 'wangwu',   '$2a$10$2GpwFmBnAa9WCxIvp0otQesHl39jYCAMG9YlYiuAezvH7R./dsw8a', '王五', 1, NOW(), NOW(), 0),
(5, 'zhaoliu',  '$2a$10$2GpwFmBnAa9WCxIvp0otQesHl39jYCAMG9YlYiuAezvH7R./dsw8a', '赵六', 1, NOW(), NOW(), 0);

-- 用户-角色：admin 为系统管理员，其余初始为普通成员
INSERT INTO `user_role` (`user_id`, `role_id`) VALUES
(1, 1), (2, 3), (3, 3), (4, 3), (5, 3);

SET FOREIGN_KEY_CHECKS = 1;
