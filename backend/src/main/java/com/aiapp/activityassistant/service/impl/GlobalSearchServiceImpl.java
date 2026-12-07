package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.Reminder;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.ReminderMapper;
import com.aiapp.activityassistant.mapper.TaskAssignmentMapper;
import com.aiapp.activityassistant.service.GlobalSearchService;
import com.aiapp.activityassistant.vo.GlobalSearchVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * 业务实现：跨模块全局搜索。
 *
 * <p>搜索范围包含活动、报名问卷、任务分工与定时提醒，所有查询都带数据级权限条件：
 * 活动仅限自己创建、自己参与或拥有全局管理权限的记录；任务/提醒仅限分配给自己的记录，
 * 以及自己创建活动下的记录；问卷仅限已发布或自己活动下的记录。</p>
 *
 * <p>排序策略：标题完全匹配 &gt; 标题前缀匹配 &gt; 标题包含 &gt; 仅正文命中，
 * 同分时保留数据库的更新时间倒序，保证最相关的结果排在前面。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class GlobalSearchServiceImpl implements GlobalSearchService {

    /** 每个模块默认返回条数 */
    private static final int DEFAULT_LIMIT = 5;
    /** 每个模块最多返回条数，防止一次拉取过多数据 */
    private static final int MAX_LIMIT = 10;
    /** 先多取一些候选再按相关度排序，避免只按更新时间截断导致漏掉最佳匹配 */
    private static final int FETCH_MULTIPLIER = 4;
    /** 摘要关键词前后保留的字符数 */
    private static final int SNIPPET_RADIUS = 36;

    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ActivityMapper activityMapper;
    private final QuestionnaireMapper questionnaireMapper;
    private final TaskAssignmentMapper taskAssignmentMapper;
    private final ReminderMapper reminderMapper;

    /**
     * 按关键词聚合搜索当前用户可见的业务数据。
     */
    @Override
    public GlobalSearchVO search(String keyword, Integer limit) {
        String kw = keyword == null ? "" : keyword.trim();
        GlobalSearchVO result = new GlobalSearchVO();
        result.setKeyword(kw);
        // 空关键词直接返回，避免退化成全表扫描
        if (kw.isEmpty()) {
            return result;
        }

        int size = limit == null || limit < 1 ? DEFAULT_LIMIT : Math.min(limit, MAX_LIMIT);
        Long userId = UserContext.getCurrentUserId();
        // 自己创建的活动 ID：任务、提醒、问卷等模块的"可管理范围"都由此派生
        List<Long> myActivityIds = listMyActivityIds(userId);

        List<GlobalSearchVO.Group> groups = new ArrayList<>();
        // 按模块权限过滤：没有该模块查看权限的用户不会看到对应分组
        if (UserContext.hasPermission("activity:view")) {
            addGroup(groups, "activity", "活动", searchActivities(kw, userId, size));
        }
        if (UserContext.hasPermission("questionnaire:view")) {
            addGroup(groups, "questionnaire", "报名问卷", searchQuestionnaires(kw, myActivityIds, size));
        }
        if (UserContext.hasPermission("task:view")) {
            addGroup(groups, "task", "任务分工", searchTasks(kw, userId, myActivityIds, size));
        }
        if (UserContext.hasPermission("reminder:view")) {
            addGroup(groups, "reminder", "定时提醒", searchReminders(kw, userId, myActivityIds, size));
        }

        result.setGroups(groups);
        result.setTotal(groups.stream().mapToInt(group -> group.getItems().size()).sum());
        return result;
    }

    /**
     * 查询当前用户可见的活动：创建人、参与成员，或拥有活动管理权限时查看全部。
     */
    private List<GlobalSearchVO.Item> searchActivities(String keyword, Long userId, int limit) {
        LambdaQueryWrapper<Activity> wrapper = new LambdaQueryWrapper<>();
        wrapper.and(w -> w.like(Activity::getTitle, keyword)
                .or().like(Activity::getDescription, keyword)
                .or().like(Activity::getIntroduction, keyword)
                .or().like(Activity::getLocation, keyword));
        // 有全局管理权限（如管理员/负责人）可搜索所有活动，否则只看自己创建或参与的活动
        if (!UserContext.hasPermission("activity:manage")) {
            wrapper.and(scope -> scope.eq(Activity::getCreatorId, userId)
                    .or().apply("FIND_IN_SET({0}, REPLACE(REPLACE(IFNULL(member_ids, ''), '[', ''), ']', '')) > 0",
                            String.valueOf(userId)));
        }
        wrapper.orderByDesc(Activity::getUpdateTime).last("LIMIT " + fetchSize(limit));

        List<Activity> rows = activityMapper.selectList(wrapper);
        return rank(rows, keyword, limit, Activity::getTitle).stream()
                .map(activity -> toActivityItem(activity, keyword))
                .toList();
    }

    /**
     * 查询可见的报名/反馈问卷：已发布问卷对登录用户开放，自己活动下的问卷不受发布状态限制。
     */
    private List<GlobalSearchVO.Item> searchQuestionnaires(String keyword, List<Long> myActivityIds, int limit) {
        LambdaQueryWrapper<Questionnaire> wrapper = new LambdaQueryWrapper<>();
        wrapper.and(w -> w.like(Questionnaire::getTitle, keyword)
                .or().like(Questionnaire::getDescription, keyword));
        wrapper.and(scope -> {
            scope.eq(Questionnaire::getStatus, 1);
            if (!myActivityIds.isEmpty()) {
                scope.or().in(Questionnaire::getActivityId, myActivityIds);
            }
        });
        wrapper.orderByDesc(Questionnaire::getUpdateTime).last("LIMIT " + fetchSize(limit));

        List<Questionnaire> rows = questionnaireMapper.selectList(wrapper);
        return rank(rows, keyword, limit, Questionnaire::getTitle).stream()
                .map(questionnaire -> toQuestionnaireItem(questionnaire, keyword))
                .toList();
    }

    /**
     * 查询任务：分配给自己的任务，或自己创建活动下的全部任务。
     */
    private List<GlobalSearchVO.Item> searchTasks(String keyword, Long userId, List<Long> myActivityIds, int limit) {
        LambdaQueryWrapper<TaskAssignment> wrapper = new LambdaQueryWrapper<>();
        wrapper.and(w -> w.like(TaskAssignment::getTitle, keyword)
                .or().like(TaskAssignment::getDescription, keyword)
                .or().like(TaskAssignment::getAssigneeName, keyword));
        wrapper.and(scope -> {
            scope.eq(TaskAssignment::getAssigneeId, userId);
            if (!myActivityIds.isEmpty()) {
                scope.or().in(TaskAssignment::getActivityId, myActivityIds);
            }
        });
        wrapper.orderByDesc(TaskAssignment::getUpdateTime).last("LIMIT " + fetchSize(limit));

        List<TaskAssignment> rows = taskAssignmentMapper.selectList(wrapper);
        return rank(rows, keyword, limit, TaskAssignment::getTitle).stream()
                .map(task -> toTaskItem(task, keyword))
                .toList();
    }

    /**
     * 查询提醒：发给自己的提醒，或自己创建活动下的全部提醒。
     */
    private List<GlobalSearchVO.Item> searchReminders(String keyword, Long userId, List<Long> myActivityIds, int limit) {
        LambdaQueryWrapper<Reminder> wrapper = new LambdaQueryWrapper<>();
        wrapper.and(w -> w.like(Reminder::getTitle, keyword)
                .or().like(Reminder::getContent, keyword));
        wrapper.and(scope -> {
            scope.eq(Reminder::getTargetUserId, userId);
            if (!myActivityIds.isEmpty()) {
                scope.or().in(Reminder::getActivityId, myActivityIds);
            }
        });
        wrapper.orderByDesc(Reminder::getUpdateTime).last("LIMIT " + fetchSize(limit));

        List<Reminder> rows = reminderMapper.selectList(wrapper);
        return rank(rows, keyword, limit, Reminder::getTitle).stream()
                .map(reminder -> toReminderItem(reminder, keyword))
                .toList();
    }

    /**
     * 查询当前用户创建的活动 ID，用于派生其他模块的数据权限范围。
     */
    private List<Long> listMyActivityIds(Long userId) {
        return activityMapper.selectList(new LambdaQueryWrapper<Activity>()
                        .select(Activity::getId)
                        .eq(Activity::getCreatorId, userId)).stream()
                .map(Activity::getId)
                .toList();
    }

    /**
     * 按标题相关度排序并截断；同分时保留原查询的更新时间倒序。
     */
    private <T> List<T> rank(List<T> rows, String keyword, int limit, Function<T, String> titleGetter) {
        return rows.stream()
                .sorted(Comparator.comparingInt(
                        (T row) -> relevance(titleGetter.apply(row), keyword)).reversed())
                .limit(limit)
                .toList();
    }

    /**
     * 标题相关度打分：完全匹配 &gt; 前缀匹配 &gt; 包含匹配 &gt; 仅正文命中。
     */
    private int relevance(String title, String keyword) {
        if (title == null || title.isBlank()) {
            return 0;
        }
        String normalizedTitle = title.toLowerCase(Locale.ROOT);
        String normalizedKeyword = keyword.toLowerCase(Locale.ROOT);
        if (normalizedTitle.equals(normalizedKeyword)) {
            return 100;
        }
        if (normalizedTitle.startsWith(normalizedKeyword)) {
            return 80;
        }
        if (normalizedTitle.contains(normalizedKeyword)) {
            return 60;
        }
        return 20;
    }

    /**
     * 取候选条数：多取一些再排序截断。
     */
    private int fetchSize(int limit) {
        return limit * FETCH_MULTIPLIER;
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
            int start = Math.max(0, hit - SNIPPET_RADIUS);
            int end = Math.min(plain.length(), hit + keyword.length() + SNIPPET_RADIUS);
            return (start > 0 ? "…" : "") + plain.substring(start, end) + (end < plain.length() ? "…" : "");
        }
        // 第二轮：没有字段直接包含关键词（例如只命中标签等），退化为首段摘要
        for (String candidate : candidates) {
            String plain = plainText(candidate);
            if (!plain.isEmpty()) {
                return plain.length() <= SNIPPET_RADIUS * 2
                        ? plain
                        : plain.substring(0, SNIPPET_RADIUS * 2) + "…";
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

    private void addGroup(List<GlobalSearchVO.Group> groups, String type, String label,
                          List<GlobalSearchVO.Item> items) {
        if (items.isEmpty()) {
            return;
        }
        GlobalSearchVO.Group group = new GlobalSearchVO.Group();
        group.setType(type);
        group.setLabel(label);
        group.setItems(items);
        groups.add(group);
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
