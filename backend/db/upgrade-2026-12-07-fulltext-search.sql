-- ======================================================================
-- 升级脚本：全局搜索 MySQL 全文索引（可选）
-- 日期：2026-12-07
--
-- 说明：
--   1. 应用启动时 FullTextIndexInitializer 会自动检查并创建这些索引；
--      本脚本用于数据库账号没有 DDL 权限、需要 DBA 手动执行的场景。
--   2. 使用 ngram 分词器支持中文，需要 MySQL 8.0+（ngram 为内置解析器）。
--   3. 索引列必须与 GlobalSearchMapper.xml 中 MATCH 的列完全一致，修改时需同步。
--   4. 索引已存在时 ALTER 会报 1061，可忽略或先执行 SHOW INDEX 确认。
-- ======================================================================

-- 活动：标题 / 描述 / 介绍 / 地点
ALTER TABLE `activity`
    ADD FULLTEXT INDEX `ft_global_activity` (`title`, `description`, `introduction`, `location`)
        WITH PARSER ngram;

-- 报名问卷：标题 / 描述
ALTER TABLE `questionnaire`
    ADD FULLTEXT INDEX `ft_global_questionnaire` (`title`, `description`)
        WITH PARSER ngram;

-- 任务分工：标题 / 描述 / 负责人姓名
ALTER TABLE `task_assignment`
    ADD FULLTEXT INDEX `ft_global_task` (`title`, `description`, `assignee_name`)
        WITH PARSER ngram;

-- 定时提醒：标题 / 内容
ALTER TABLE `reminder`
    ADD FULLTEXT INDEX `ft_global_reminder` (`title`, `content`)
        WITH PARSER ngram;
