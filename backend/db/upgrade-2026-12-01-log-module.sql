-- 日志模块细化：历史日志按 request_uri 回填为页面级模块名
-- 执行方式：
--   mysql.exe -uroot -proot activity_assistant -e "source e:/template-web/backend/db/upgrade-2026-12-01-log-module.sql"

-- 活动相关页面
UPDATE sys_log SET module = '我的参与' WHERE deleted = 0 AND request_uri = '/activities/participated';
UPDATE sys_log SET module = '我的活动' WHERE deleted = 0 AND request_uri = '/activities/mine';
UPDATE sys_log SET module = '活动动态' WHERE deleted = 0 AND request_uri REGEXP '^/activities/[0-9]+/event-logs$';
UPDATE sys_log SET module = '活动资料' WHERE deleted = 0 AND request_uri REGEXP '^/activities/[0-9]+/files$';
UPDATE sys_log SET module = '报名看板' WHERE deleted = 0 AND request_uri REGEXP '^/activities/[0-9]+/registration$';
UPDATE sys_log SET module = 'AI 策划' WHERE deleted = 0 AND request_uri REGEXP '^/activities/[0-9]+/generate$';
UPDATE sys_log SET module = '活动策划' WHERE deleted = 0
    AND request_uri REGEXP '^/activities/[0-9]+/(draft|publish|review|confirm-tasks|cancel)$';
UPDATE sys_log SET module = '活动群聊' WHERE deleted = 0 AND request_uri REGEXP '^/activities/[0-9]+/messages$';
UPDATE sys_log SET module = '活动详情' WHERE deleted = 0 AND request_uri REGEXP '^/activities/[0-9]+$';

-- 问卷相关页面
UPDATE sys_log SET module = '报名问卷' WHERE deleted = 0 AND request_uri = '/questionnaires/published';
UPDATE sys_log SET module = '为你推荐' WHERE deleted = 0 AND request_uri = '/questionnaires/recommended';
UPDATE sys_log SET module = '我报名的' WHERE deleted = 0 AND request_uri = '/questionnaires/registered';
UPDATE sys_log SET module = '我点赞的' WHERE deleted = 0 AND request_uri = '/questionnaires/liked';
UPDATE sys_log SET module = '我发布的' WHERE deleted = 0 AND request_uri = '/questionnaires/mine';
UPDATE sys_log SET module = '点赞' WHERE deleted = 0 AND request_uri REGEXP '^/questionnaires/[0-9]+/like$';
UPDATE sys_log SET module = '答卷导出' WHERE deleted = 0 AND request_uri REGEXP '^/questionnaires/[0-9]+/responses/export$';
UPDATE sys_log SET module = '报名答卷' WHERE deleted = 0 AND request_uri REGEXP '^/questionnaires/[0-9]+/responses$';
UPDATE sys_log SET module = '报名统计' WHERE deleted = 0 AND request_uri REGEXP '^/questionnaires/[0-9]+/statistics$';
UPDATE sys_log SET module = '问卷发布' WHERE deleted = 0 AND request_uri REGEXP '^/questionnaires/[0-9]+/publish$';
UPDATE sys_log SET module = '问卷截止' WHERE deleted = 0 AND request_uri REGEXP '^/questionnaires/[0-9]+/close$';
UPDATE sys_log SET module = '问卷详情' WHERE deleted = 0 AND request_uri REGEXP '^/questionnaires/[0-9]+$';

-- 任务、提醒与消息
UPDATE sys_log SET module = '我的任务' WHERE deleted = 0 AND request_uri = '/tasks/mine';
UPDATE sys_log SET module = '我的提醒' WHERE deleted = 0 AND request_uri = '/reminders/my';
UPDATE sys_log SET module = '未读消息' WHERE deleted = 0 AND request_uri = '/messages/unread-count';

-- 认证与日志中心
UPDATE sys_log SET module = '登录' WHERE deleted = 0
    AND request_uri IN ('/auth/login', '/auth/login-by-email-code', '/auth/captcha');
UPDATE sys_log SET module = '登录态' WHERE deleted = 0 AND request_uri = '/auth/current';
UPDATE sys_log SET module = '日志概览' WHERE deleted = 0 AND request_uri = '/logs/overview';
UPDATE sys_log SET module = '行为分析' WHERE deleted = 0 AND request_uri = '/logs/behavior';
UPDATE sys_log SET module = '相关推荐' WHERE deleted = 0 AND request_uri = '/logs/recommend';
UPDATE sys_log SET module = '用户管理' WHERE deleted = 0 AND request_uri LIKE '/admin/users%';
UPDATE sys_log SET module = '角色权限' WHERE deleted = 0 AND request_uri LIKE '/admin/roles%';
