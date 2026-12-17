package com.aiapp.activityassistant.agent;

import com.aiapp.activityassistant.ai.AiProvider;
import com.aiapp.activityassistant.ai.AiProviderRouter;
import com.aiapp.activityassistant.dto.ActivityGenerateDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ActivityEventLog;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：Planner 的 AI 结果解析、成员分配、兜底方案与复盘 JSON 规范化。
 */
@ExtendWith(MockitoExtension.class)
class PlannerTest {

    @Mock
    private AiProviderRouter aiProviderRouter;
    @Mock
    private UserService userService;
    @Mock
    private AiProvider aiProvider;

    private Planner planner;

    @BeforeEach
    void setUp() {
        planner = new Planner(aiProviderRouter, userService);
    }

    @Test
    @DisplayName("解析 AI 返回的策划、介绍、物料、任务与问卷")
    void planParsesValidAiJson() {
        Activity activity = activity();
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);
        options.setMaterials(true);
        options.setQuestionnaire(true);
        options.setIntroduction(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("""
                {
                  "planContent": "策划内容",
                  "introduction": "活动介绍",
                  "materials": [{"name":"横幅","quantity":2,"unit":"条","unitPrice":"30"}],
                  "tasks": [{"title":"采购","description":"买物资","assigneeIndex":1,
                             "assigneeName":"张三","deadlineOffsetHours":48}],
                  "questions": [{"title":"是否参加","type":"single","required":true,
                                 "options":["是","否"]}]
                }
                """);

        PlannerResult result = planner.plan(activity, options);

        assertEquals("策划内容", result.getPlanContent());
        assertEquals("活动介绍", result.getIntroduction());
        assertEquals(1, result.getMaterials().size());
        assertEquals("横幅", result.getMaterials().get(0).getName());
        assertEquals(2, result.getMaterials().get(0).getQuantity());
        assertEquals(1, result.getTasks().size());
        assertEquals("采购", result.getTasks().get(0).getTitle());
        assertEquals("张三", result.getTasks().get(0).getAssigneeName());
        assertNotNull(result.getTasks().get(0).getDeadline());
        assertEquals(1, result.getQuestions().size());
        assertEquals("是否参加", result.getQuestions().get(0).getTitle());
        assertEquals(List.of("是", "否"), result.getQuestions().get(0).getOptions());
    }

    @Test
    @DisplayName("AI 调用失败时返回兜底策划与最简问卷")
    void planAiFailureUsesFallback() {
        Activity activity = activity();
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setIntroduction(true);
        options.setQuestionnaire(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenThrow(new RuntimeException("AI down"));

        PlannerResult result = planner.plan(activity, options);

        assertTrue(result.getPlanContent().contains("兜底策划"));
        assertTrue(result.getIntroduction().contains("元旦晚会"));
        assertEquals(1, result.getQuestions().size());
        assertEquals("是否参加", result.getQuestions().get(0).getTitle());
    }

    @Test
    @DisplayName("AI 返回非法 JSON 时回退兜底方案")
    void planInvalidJsonUsesFallback() {
        Activity activity = activity();
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setQuestionnaire(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("这不是 JSON");

        PlannerResult result = planner.plan(activity, options);

        assertTrue(result.getPlanContent().contains("兜底策划"));
        assertEquals(1, result.getQuestions().size());
    }

    @Test
    @DisplayName("任务负责人按成员序号映射到真实用户 ID")
    void planMapsMemberIndexToUserId() {
        Activity activity = activity();
        activity.setMemberIds("[2]");
        User user = new User();
        user.setId(2L);
        user.setNickname("张三");
        when(userService.listByIds(any())).thenReturn(List.of(user));
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn(
                "{\"planContent\":\"策划\",\"tasks\":[{\"title\":\"采购\",\"assigneeIndex\":1}]}");

        PlannerResult result = planner.plan(activity, options);

        assertEquals(2L, result.getTasks().get(0).getAssigneeId());
        assertEquals("张三", result.getTasks().get(0).getAssigneeName());
        verify(aiProvider).chat(anyString(), contains("张三"));
    }

    @Test
    @DisplayName("勾选提醒时按活动时间生成提醒草稿")
    void planBuildsRemindersFromActivityTime() {
        Activity activity = activity();
        activity.setStartTime(LocalDateTime.now().plusDays(2));
        activity.setCreatorId(1L);
        User creator = new User();
        creator.setId(1L);
        creator.setNickname("管理员");
        when(userService.getById(1L)).thenReturn(creator);
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setReminders(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenThrow(new RuntimeException("AI down"));

        PlannerResult result = planner.plan(activity, options);

        assertEquals(2, result.getReminders().size());
        assertEquals("管理员", result.getReminders().get(0).getTargetUserName());
        assertFalse(result.getReminders().isEmpty());
    }

    @Test
    @DisplayName("复盘会去掉 Markdown 代码块并只保留 JSON")
    void reviewNormalizesMarkdownJson() {
        Activity activity = activity();
        activity.setPlanContent("原策划");
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString()))
                .thenReturn("```json\n{\"summary\":\"活动很成功\",\"highlights\":[\"组织有序\"]}\n```");

        String review = planner.review(activity, List.of(), List.of());

        assertEquals("{\"summary\":\"活动很成功\",\"highlights\":[\"组织有序\"]}", review);
    }

    @Test
    @DisplayName("复盘 AI 失败时返回可手动填写的占位文案")
    void reviewAiFailureReturnsPlaceholder() {
        Activity activity = activity();
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenThrow(new RuntimeException("AI down"));

        String review = planner.review(activity, List.of(), List.of());

        assertEquals("（复盘生成失败，请手动填写）", review);
    }

    @Test
    @DisplayName("兼容旧调用：默认勾选全部生成项并生成提醒")
    void planWithoutOptionsSelectsAll() {
        Activity activity = activity();
        activity.setStartTime(LocalDateTime.now().plusDays(2));
        User creator = new User();
        creator.setId(1L);
        creator.setNickname("管理员");
        when(userService.getById(1L)).thenReturn(creator);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString()))
                .thenReturn("{\"planContent\":\"全量策划\",\"introduction\":\"全量介绍\"}");

        PlannerResult result = planner.plan(activity);

        assertEquals("全量策划", result.getPlanContent());
        assertEquals("全量介绍", result.getIntroduction());
        assertFalse(result.getReminders().isEmpty());
    }

    @Test
    @DisplayName("复盘会纳入反馈与全部类型的事件记录")
    void reviewIncludesFeedbackAndEventLogs() {
        Activity activity = activity();
        activity.setPlanContent("原策划");
        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setRespondentName("张三");
        response.setAnswer("非常满意");
        ActivityEventLog keyNode = eventLog(2, "关键节点");
        ActivityEventLog issue = eventLog(3, "出现问题");
        ActivityEventLog highlight = eventLog(4, "现场亮点");
        ActivityEventLog normal = eventLog(1, "普通记录");
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("{\"summary\":\"顺利完成\"}");

        String review = planner.review(activity, List.of(response),
                List.of(keyNode, issue, highlight, normal));

        assertEquals("{\"summary\":\"顺利完成\"}", review);
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);
        verify(aiProvider).chat(anyString(), promptCaptor.capture());
        String prompt = promptCaptor.getValue();
        assertTrue(prompt.contains("张三：非常满意"));
        assertTrue(prompt.contains("关键节点"));
        assertTrue(prompt.contains("现场亮点"));
        assertTrue(prompt.contains("出现问题"));
    }

    @Test
    @DisplayName("物料单价不是数字时保留为空而不阻断解析")
    void planIgnoresMalformedMaterialPrice() {
        Activity activity = activity();
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setMaterials(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn(
                "{\"planContent\":\"策划\",\"materials\":[{\"name\":\"横幅\",\"unitPrice\":\"not-a-number\"}]}");

        PlannerResult result = planner.plan(activity, options);

        assertEquals(1, result.getMaterials().size());
        assertNull(result.getMaterials().get(0).getUnitPrice());
    }

    @Test
    @DisplayName("任务负责人支持真实 ID、姓名精确/模糊匹配和名单内轮询兜底")
    void planResolvesAllAssigneeStrategies() {
        Activity activity = activity();
        activity.setMemberIds("[2]");
        User user = new User();
        user.setId(2L);
        user.setNickname("张三");
        when(userService.listByIds(any())).thenReturn(List.of(user));
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("""
                {"planContent":"策划","tasks":[
                  {"title":"按ID","assigneeId":2},
                  {"title":"按姓名","assigneeName":"张三"},
                  {"title":"按模糊姓名","assigneeName":"张"},
                  {"title":"查无此人","assigneeName":"李四"},
                  {"title":"轮询兜底"}
                ]}
                """);

        PlannerResult result = planner.plan(activity, options);

        assertEquals(5, result.getTasks().size());
        result.getTasks().forEach(task -> {
            assertEquals(2L, task.getAssigneeId());
            assertEquals("张三", task.getAssigneeName());
        });
    }

    @Test
    @DisplayName("没有成员名单时任务负责人退化为待定或 AI 指定姓名")
    void planWithoutMembersLeavesAssigneePending() {
        Activity activity = activity();
        activity.setMemberIds(null);
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("""
                {"planContent":"策划","tasks":[
                  {"title":"未指定"},
                  {"title":"外部人员","assigneeName":"外部人员"}
                ]}
                """);

        PlannerResult result = planner.plan(activity, options);

        assertNull(result.getTasks().get(0).getAssigneeId());
        assertEquals("待定", result.getTasks().get(0).getAssigneeName());
        assertEquals("外部人员", result.getTasks().get(1).getAssigneeName());
    }

    @Test
    @DisplayName("成员数组为空或 JSON 损坏都不会阻断规划")
    void planToleratesEmptyAndMalformedMemberLists() {
        Activity activity = activity();
        activity.setMemberIds("[]");
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenThrow(new RuntimeException("AI down"));

        PlannerResult emptyMembers = planner.plan(activity, options);
        assertTrue(emptyMembers.getPlanContent().contains("兜底策划"));
        verify(userService, org.mockito.Mockito.never()).listByIds(any());

        activity.setMemberIds("[bad");
        PlannerResult malformedMembers = planner.plan(activity, options);
        assertTrue(malformedMembers.getPlanContent().contains("兜底策划"));
    }

    @Test
    @DisplayName("没有开始时间不生成提醒，临近开始时间时提醒退化为 1 分钟后")
    void planBuildsRemindersOnlyWhenStartTimeExists() {
        Activity activity = activity();
        activity.setStartTime(null);
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setReminders(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenThrow(new RuntimeException("AI down"));

        PlannerResult withoutStart = planner.plan(activity, options);
        assertTrue(withoutStart.getReminders().isEmpty());

        LocalDateTime before = LocalDateTime.now();
        activity.setStartTime(before.plusMinutes(10));
        PlannerResult soon = planner.plan(activity, options);
        assertEquals(1, soon.getReminders().size());
        assertTrue(soon.getReminders().get(0).getTriggerTime().isAfter(before));
    }

    @Test
    @DisplayName("事件记录缺少某类时提示词写入无，复盘仍能正常生成")
    void reviewFillsMissingEventTypeGroups() {
        Activity activity = activity();
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("{\"summary\":\"ok\"}");
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);

        String review = planner.review(activity, List.of(), List.of(eventLog(1, "普通记录")));

        assertEquals("{\"summary\":\"ok\"}", review);
        verify(aiProvider).chat(anyString(), promptCaptor.capture());
        assertTrue(promptCaptor.getValue().contains("（无）"));
    }

    @Test
    @DisplayName("模型返回 null 或纯文本时保留规范化边界")
    void reviewHandlesNullAndPlainTextResponses() {
        Activity activity = activity();
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn(null, "plain text");

        assertEquals("{}", planner.review(activity, List.of(), List.of()));
        assertEquals("plain text", planner.review(activity, List.of(), List.of()));
    }

    @Test
    @DisplayName("缺失预计人数、物料单价和题目选项时都能继续解析")
    void planHandlesOptionalFieldsMissing() {
        Activity activity = activity();
        activity.setExpectedCount(null);
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setMaterials(true);
        options.setQuestionnaire(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("""
                {"planContent":"策划",
                 "materials":[{"name":"横幅"},{"name":"海报","unitPrice":"null"}],
                 "questions":[{"title":"是否参加"}]}
                """);

        PlannerResult result = planner.plan(activity, options);

        assertEquals(2, result.getMaterials().size());
        assertNull(result.getMaterials().get(0).getUnitPrice());
        assertNull(result.getMaterials().get(1).getUnitPrice());
        assertTrue(result.getQuestions().get(0).getOptions().isEmpty());
    }

    @Test
    @DisplayName("成员解析跳过不存在的用户，昵称缺失用用户名，姓名模糊匹配支持反向包含")
    void planResolvesPartialMembersAndReverseFuzzyName() {
        Activity activity = activity();
        activity.setMemberIds("[2,3,4]");
        User named = new User();
        named.setId(2L);
        named.setNickname("张三");
        User noNickname = new User();
        noNickname.setId(3L);
        noNickname.setUsername("u3");
        when(userService.listByIds(any())).thenReturn(List.of(named, noNickname));
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("""
                {"planContent":"策划","tasks":[
                  {"title":"反向模糊","assigneeName":"张三丰"},
                  {"title":"用户名匹配","assigneeName":"u3"}
                ]}
                """);

        PlannerResult result = planner.plan(activity, options);

        assertEquals(2L, result.getTasks().get(0).getAssigneeId());
        assertEquals(3L, result.getTasks().get(1).getAssigneeId());
    }

    @Test
    @DisplayName("空白成员字符串不会查询用户服务")
    void planWithBlankMemberJsonSkipsUserLookup() {
        Activity activity = activity();
        activity.setMemberIds("   ");
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setTasks(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenThrow(new RuntimeException("AI down"));

        PlannerResult result = planner.plan(activity, options);

        assertTrue(result.getPlanContent().contains("兜底策划"));
        verify(userService, org.mockito.Mockito.never()).listByIds(any());
    }

    @Test
    @DisplayName("兜底提醒在创建人、地点、描述缺失时仍可生成")
    void planFallbackHandlesMissingCreatorLocationAndDescription() {
        Activity activity = activity();
        activity.setStartTime(LocalDateTime.now().plusDays(2));
        activity.setCreatorId(null);
        activity.setLocation(null);
        activity.setDescription(null);
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        options.setIntroduction(true);
        options.setReminders(true);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenThrow(new RuntimeException("AI down"));

        PlannerResult result = planner.plan(activity, options);

        assertTrue(result.getIntroduction().contains("欢迎参加"));
        assertEquals(2, result.getReminders().size());
        assertNull(result.getReminders().get(0).getTargetUserName());
    }

    @Test
    @DisplayName("反馈与事件的空字段不会阻断复盘")
    void reviewHandlesNullFeedbackAndEventFields() {
        Activity activity = activity();
        QuestionnaireResponse response = new QuestionnaireResponse();
        ActivityEventLog unknownType = new ActivityEventLog();
        unknownType.setContent("未知类型");
        ActivityEventLog noTime = eventLog(1, "无时间记录");
        noTime.setOccurredAt(null);
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("{\"summary\":\"ok\"}");
        ArgumentCaptor<String> promptCaptor = ArgumentCaptor.forClass(String.class);

        String review = planner.review(activity, List.of(response), List.of(unknownType, noTime));

        assertEquals("{\"summary\":\"ok\"}", review);
        verify(aiProvider).chat(anyString(), promptCaptor.capture());
        assertTrue(promptCaptor.getValue().contains("匿名："));
        assertTrue(promptCaptor.getValue().contains("无时间记录"));
    }

    @Test
    @DisplayName("AI 返回只有左大括号的文本时也走兜底")
    void planMalformedOpeningBraceFallsBack() {
        Activity activity = activity();
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("prefix {");

        PlannerResult result = planner.plan(activity, options);

        assertTrue(result.getPlanContent().contains("兜底策划"));
    }

    @Test
    @DisplayName("复盘文本没有完整大括号时保留原文")
    void reviewMalformedBraceReturnsSourceText() {
        Activity activity = activity();
        when(aiProviderRouter.choose()).thenReturn(aiProvider);
        when(aiProvider.chat(anyString(), anyString())).thenReturn("prefix {");

        String review = planner.review(activity, List.of(), List.of());

        assertEquals("prefix {", review);
    }

    private ActivityEventLog eventLog(int type, String content) {
        ActivityEventLog log = new ActivityEventLog();
        log.setEventType(type);
        log.setContent(content);
        log.setOccurredAt(LocalDateTime.now());
        return log;
    }

    private Activity activity() {
        Activity activity = new Activity();
        activity.setId(1L);
        activity.setCreatorId(1L);
        activity.setTitle("元旦晚会");
        activity.setDescription("辞旧迎新");
        activity.setStartTime(LocalDateTime.now().plusDays(2));
        activity.setEndTime(LocalDateTime.now().plusDays(2).plusHours(3));
        activity.setLocation("学生活动中心");
        activity.setExpectedCount(80);
        return activity;
    }
}
