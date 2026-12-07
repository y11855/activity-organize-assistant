package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.config.FullTextIndexInitializer;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.Reminder;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.mapper.GlobalSearchMapper;
import com.aiapp.activityassistant.service.GlobalSearchService;
import com.aiapp.activityassistant.vo.GlobalSearchVO;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 业务实现：跨模块全局全文搜索。
 *
 * <p>搜索范围包含活动、报名问卷、任务分工与定时提醒，所有查询都带数据级权限条件：
 * 活动仅限自己创建、自己参与或拥有全局管理权限的记录；任务/提醒仅限分配给自己的记录，
 * 以及自己创建活动下的记录；问卷仅限已发布或自己活动下的记录。</p>
 *
 * <p>检索优先走 MySQL FULLTEXT（ngram 分词，支持中文）的 MATCH 查询；索引未就绪、
 * 关键词少于 2 个字符或数据库不支持时自动退化为 LIKE。全文命中 0 条时也会再兜底一次 LIKE，
 * 避免停用词/分词边界导致漏搜。排序由 SQL 完成：全文模式按相关度得分，LIKE 模式按
 * 「标题完全匹配 &gt; 前缀匹配 &gt; 包含匹配」，同分时按更新时间倒序。</p>
 */
@Service
@RequiredArgsConstructor
public class GlobalSearchServiceImpl implements GlobalSearchService {

    /** 单模块分页的最大条数，防止一次拉取过多数据 */
    private static final int MAX_PAGE_SIZE = 10;
    /** 全部模式下每个模块展示的预览条数 */
    private static final int PREVIEW_SIZE = 5;
    /** 合法模块编码，顺序与结果分组一致 */
    private static final List<String> MODULES = List.of("activity", "questionnaire", "task", "reminder");

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final GlobalSearchMapper globalSearchMapper;
    private final FullTextIndexInitializer fullTextIndexInitializer;

    /**
     * 按关键词聚合搜索当前用户可见的业务数据。
     */
    @Override
    public GlobalSearchVO search(String keyword, String type, PageQuery pageQuery) {
        PageQuery query = pageQuery == null ? new PageQuery() : pageQuery;
        String kw = keyword == null ? "" : keyword.trim();
        String requestedType = normalizeType(type);

        GlobalSearchVO result = new GlobalSearchVO();
        result.setKeyword(kw);
        result.setType(requestedType);
        result.setPage(query.getPage().intValue());
        // 全部模式每组只取预览条数，单模块模式按前端分页参数取数
        int size = "all".equals(requestedType)
                ? PREVIEW_SIZE
                : Math.min(query.getSize().intValue(), MAX_PAGE_SIZE);
        result.setSize(size);
        // 空关键词直接返回，避免退化成全表扫描
        if (kw.isEmpty()) {
            return result;
        }

        Long userId = UserContext.getCurrentUserId();
        boolean manage = UserContext.hasPermission("activity:manage");
        long selectedTotal = 0;

        if (UserContext.hasPermission("activity:view")) {
            boolean fullText = useFullText("activity", kw);
            long count = globalSearchMapper.countActivities(kw, userId, manage, fullText);
            // 全文索引可能因为停用词/分词边界返回 0，此时再用 LIKE 兜底一次，避免漏搜
            if (fullText && count == 0) {
                fullText = false;
                count = globalSearchMapper.countActivities(kw, userId, manage, false);
            }
            result.getCounts().put("activity", toInt(count));
            if (wanted(requestedType, "activity")) {
                List<Activity> rows = globalSearchMapper.searchActivities(
                        kw, userId, manage, fullText, offset(requestedType, result.getPage(), size), size);
                addGroup(result.getGroups(), "activity", "活动", count,
                        rows.stream().map(row -> toActivityItem(row, kw)).toList());
                selectedTotal = count;
            }
        }

        if (UserContext.hasPermission("questionnaire:view")) {
            boolean fullText = useFullText("questionnaire", kw);
            long count = globalSearchMapper.countQuestionnaires(kw, userId, fullText);
            if (fullText && count == 0) {
                fullText = false;
                count = globalSearchMapper.countQuestionnaires(kw, userId, false);
            }
            result.getCounts().put("questionnaire", toInt(count));
            if (wanted(requestedType, "questionnaire")) {
                List<Questionnaire> rows = globalSearchMapper.searchQuestionnaires(
                        kw, userId, fullText, offset(requestedType, result.getPage(), size), size);
                addGroup(result.getGroups(), "questionnaire", "报名问卷", count,
                        rows.stream().map(row -> toQuestionnaireItem(row, kw)).toList());
                selectedTotal = count;
            }
        }

        if (UserContext.hasPermission("task:view")) {
            boolean fullText = useFullText("task_assignment", kw);
            long count = globalSearchMapper.countTasks(kw, userId, fullText);
            if (fullText && count == 0) {
                fullText = false;
                count = globalSearchMapper.countTasks(kw, userId, false);
            }
            result.getCounts().put("task", toInt(count));
            if (wanted(requestedType, "task")) {
                List<TaskAssignment> rows = globalSearchMapper.searchTasks(
                        kw, userId, fullText, offset(requestedType, result.getPage(), size), size);
                addGroup(result.getGroups(), "task", "任务分工", count,
                        rows.stream().map(row -> toTaskItem(row, kw)).toList());
                selectedTotal = count;
            }
        }

        if (UserContext.hasPermission("reminder:view")) {
            boolean fullText = useFullText("reminder", kw);
            long count = globalSearchMapper.countReminders(kw, userId, fullText);
            if (fullText && count == 0) {
                fullText = false;
                count = globalSearchMapper.countReminders(kw, userId, false);
            }
            result.getCounts().put("reminder", toInt(count));
            if (wanted(requestedType, "reminder")) {
                List<Reminder> rows = globalSearchMapper.searchReminders(
                        kw, userId, fullText, offset(requestedType, result.getPage(), size), size);
                addGroup(result.getGroups(), "reminder", "定时提醒", count,
                        rows.stream().map(row -> toReminderItem(row, kw)).toList());
                selectedTotal = count;
            }
        }

        // 全部模式的总数是各模块之和；单模块模式只统计当前模块
        result.setTotal("all".equals(requestedType)
                ? toInt(result.getCounts().values().stream().mapToLong(Integer::longValue).sum())
                : toInt(selectedTotal));
        return result;
    }

    /**
     * 判断当前模块是否启用全文索引：索引已创建且关键词至少 2 个字符。
     *
     * <p>ngram 默认 token 长度为 2，单字查询没有可匹配的 token，必须回退 LIKE。</p>
     */
    private boolean useFullText(String table, String keyword) {
        return fullTextIndexInitializer.isReady(table)
                && keyword.codePointCount(0, keyword.length()) >= 2;
    }

    /**
     * 模块筛选是否命中当前模块：all 表示全部模块。
     */
    private boolean wanted(String requestedType, String module) {
        return "all".equals(requestedType) || requestedType.equals(module);
    }

    /**
     * 分页偏移量：全部模式固定从第 1 条开始取预览。
     */
    private long offset(String requestedType, int page, int size) {
        return "all".equals(requestedType) ? 0L : (long) (page - 1) * size;
    }

    /**
     * 归一化模块编码，非法值按 all 处理。
     */
    private String normalizeType(String type) {
        if (type == null || type.isBlank()) {
            return "all";
        }
        String normalized = type.trim().toLowerCase(Locale.ROOT);
        return MODULES.contains(normalized) ? normalized : "all";
    }

    /**
     * 总数转 int：极端情况下做上限保护，避免溢出。
     */
    private int toInt(long value) {
        return value > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) value;
    }

    /**
     * 添加分组：没有命中时跳过分组，避免前端渲染空卡片。
     */
    private void addGroup(List<GlobalSearchVO.Group> groups, String type, String label, long total,
                          List<GlobalSearchVO.Item> items) {
        if (total <= 0 && items.isEmpty()) {
            return;
        }
        GlobalSearchVO.Group group = new GlobalSearchVO.Group();
        group.setType(type);
        group.setLabel(label);
        group.setTotal(toInt(total));
        group.setItems(items);
        groups.add(group);
    }

    /**
     * 生成关键词附近的摘要，优先选择真正包含关键词的字段。
     */
    private String snippet(String keyword, String... candidates) {
        String normalizedKeyword = keyword.toLowerCase(Locale.ROOT);
        // 第一轮：找包含关键词的字段，截取命中位置前后文
        for (String candidate : candidates) {
            String plain = plainText(candidate);
            if (plain.isEmpty()) {
                continue;
            }
            int hit = plain.toLowerCase(Locale.ROOT).indexOf(normalizedKeyword);
            if (hit < 0) {
                continue;
            }
            int radius = 36;
            int start = Math.max(0, hit - radius);
            int end = Math.min(plain.length(), hit + keyword.length() + radius);
            return (start > 0 ? "…" : "") + plain.substring(start, end) + (end < plain.length() ? "…" : "");
        }
        // 第二轮：没有字段直接包含关键词（例如只命中标签等），退化为首段摘要
        for (String candidate : candidates) {
            String plain = plainText(candidate);
            if (!plain.isEmpty()) {
                return plain.length() <= 72 ? plain : plain.substring(0, 72) + "…";
            }
        }
        return "";
    }

    /**
     * 摘要展示前压缩空白，避免多行文本撑高列表。
     */
    private String plainText(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }

    private GlobalSearchVO.Item toActivityItem(Activity activity, String keyword) {
        GlobalSearchVO.Item item = new GlobalSearchVO.Item();
        item.setId(String.valueOf(activity.getId()));
        item.setTitle(activity.getTitle());
        item.setSnippet(snippet(keyword, activity.getIntroduction(), activity.getDescription(),
                activity.getLocation(), activity.getTitle()));
        item.setRoute("/activities/" + activity.getId());

        StringBuilder meta = new StringBuilder(activityStatusLabel(activity.getStatus()));
        if (activity.getLocation() != null && !activity.getLocation().isBlank()) {
            meta.append(" · ").append(activity.getLocation());
        }
        if (activity.getStartTime() != null) {
            meta.append(" · ").append(activity.getStartTime().format(DATE_TIME));
        }
        item.setMeta(meta.toString());
        return item;
    }

    private GlobalSearchVO.Item toQuestionnaireItem(Questionnaire questionnaire, String keyword) {
        GlobalSearchVO.Item item = new GlobalSearchVO.Item();
        item.setId(String.valueOf(questionnaire.getId()));
        item.setTitle(questionnaire.getTitle());
        item.setSnippet(snippet(keyword, questionnaire.getDescription(), questionnaire.getTitle()));
        // 已发布问卷直接进填写页；未发布/已截止的问卷回到问卷列表
        item.setRoute(Integer.valueOf(1).equals(questionnaire.getStatus())
                ? "/questionnaires/" + questionnaire.getId() + "/fill"
                : "/questionnaires");
        item.setMeta((Integer.valueOf(2).equals(questionnaire.getType()) ? "活动反馈问卷" : "报名问卷")
                + " · " + questionnaireStatusLabel(questionnaire.getStatus()));
        return item;
    }

    private GlobalSearchVO.Item toTaskItem(TaskAssignment task, String keyword) {
        GlobalSearchVO.Item item = new GlobalSearchVO.Item();
        item.setId(String.valueOf(task.getId()));
        item.setTitle(task.getTitle());
        item.setSnippet(snippet(keyword, task.getDescription(), task.getAssigneeName(), task.getTitle()));
        item.setRoute("/tasks");

        StringBuilder meta = new StringBuilder(taskStatusLabel(task.getStatus()));
        if (task.getAssigneeName() != null && !task.getAssigneeName().isBlank()) {
            meta.append(" · 负责人 ").append(task.getAssigneeName());
        }
        if (task.getDeadline() != null) {
            meta.append(" · 截止 ").append(task.getDeadline().format(DATE_TIME));
        }
        item.setMeta(meta.toString());
        return item;
    }

    private GlobalSearchVO.Item toReminderItem(Reminder reminder, String keyword) {
        GlobalSearchVO.Item item = new GlobalSearchVO.Item();
        item.setId(String.valueOf(reminder.getId()));
        item.setTitle(reminder.getTitle());
        item.setSnippet(snippet(keyword, reminder.getContent(), reminder.getTitle()));
        item.setRoute("/reminders");

        StringBuilder meta = new StringBuilder(reminderStatusLabel(reminder.getStatus()));
        LocalDateTime triggerTime = reminder.getTriggerTime();
        if (triggerTime != null) {
            meta.append(" · 触发时间 ").append(triggerTime.format(DATE_TIME));
        }
        item.setMeta(meta.toString());
        return item;
    }

    private String activityStatusLabel(Integer status) {
        if (status == null) {
            return "未知状态";
        }
        return switch (status) {
            case 0 -> "草稿";
            case 1 -> "策划中";
            case 2 -> "执行中";
            case 3 -> "已完成";
            case 4 -> "已取消";
            case 5 -> "待确认";
            default -> "未知状态";
        };
    }

    private String questionnaireStatusLabel(Integer status) {
        if (status == null) {
            return "未知状态";
        }
        return switch (status) {
            case 0 -> "未发布";
            case 1 -> "已发布";
            case 2 -> "已截止";
            default -> "未知状态";
        };
    }

    private String taskStatusLabel(Integer status) {
        if (status == null) {
            return "未知状态";
        }
        return switch (status) {
            case 0 -> "待开始";
            case 1 -> "进行中";
            case 2 -> "已完成";
            case 3 -> "已逾期";
            default -> "未知状态";
        };
    }

    private String reminderStatusLabel(Integer status) {
        if (status == null) {
            return "未知状态";
        }
        return switch (status) {
            case 0 -> "待触发";
            case 1 -> "已发送";
            case 2 -> "已取消";
            case 3 -> "发送失败";
            default -> "未知状态";
        };
    }
}
