package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.config.FullTextIndexInitializer;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.Reminder;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.mapper.GlobalSearchMapper;
import com.aiapp.activityassistant.vo.GlobalSearchVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：全局搜索的分组、分页、全文/降级切换与空关键词短路。
 *
 * <p>不依赖数据库与 Elasticsearch，Mapper 与全文索引状态全部 Mock。</p>
 */
@ExtendWith(MockitoExtension.class)
class GlobalSearchServiceImplTest {

    private static final Long USER_ID = 1L;
    private static final List<String> ALL_PERMISSIONS = List.of(
            "activity:view", "questionnaire:view", "task:view", "reminder:view");

    @Mock
    private GlobalSearchMapper globalSearchMapper;

    @Mock
    private FullTextIndexInitializer fullTextIndexInitializer;

    private GlobalSearchServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new GlobalSearchServiceImpl(globalSearchMapper, fullTextIndexInitializer);
        UserContext.setCurrentUser(USER_ID, List.of("member"), ALL_PERMISSIONS);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    void searchAllGroupsReturnsPreviewAndCounts() {
        String keyword = "活动";
        when(fullTextIndexInitializer.isReady(anyString())).thenReturn(true);
        when(globalSearchMapper.countActivities(keyword, USER_ID, false, true)).thenReturn(12L);
        when(globalSearchMapper.countQuestionnaires(keyword, USER_ID, true)).thenReturn(3L);
        when(globalSearchMapper.countTasks(keyword, USER_ID, true)).thenReturn(5L);
        when(globalSearchMapper.countReminders(keyword, USER_ID, true)).thenReturn(2L);

        Activity activity = new Activity();
        activity.setId(100L);
        activity.setTitle("团建活动");
        activity.setStatus(2);
        activity.setLocation("操场");
        activity.setStartTime(LocalDateTime.of(2026, 12, 20, 18, 0));
        Questionnaire questionnaire = new Questionnaire();
        questionnaire.setId(200L);
        questionnaire.setTitle("团建报名");
        questionnaire.setStatus(1);
        questionnaire.setType(1);
        TaskAssignment task = new TaskAssignment();
        task.setId(300L);
        task.setTitle("采购物资");
        task.setStatus(0);
        task.setAssigneeName("张三");
        Reminder reminder = new Reminder();
        reminder.setId(400L);
        reminder.setTitle("活动提醒");
        reminder.setStatus(0);
        reminder.setTriggerTime(LocalDateTime.of(2026, 12, 20, 17, 0));

        when(globalSearchMapper.searchActivities(keyword, USER_ID, false, true, 0L, 5))
                .thenReturn(List.of(activity));
        when(globalSearchMapper.searchQuestionnaires(keyword, USER_ID, true, 0L, 5))
                .thenReturn(List.of(questionnaire));
        when(globalSearchMapper.searchTasks(keyword, USER_ID, true, 0L, 5))
                .thenReturn(List.of(task));
        when(globalSearchMapper.searchReminders(keyword, USER_ID, true, 0L, 5))
                .thenReturn(List.of(reminder));

        GlobalSearchVO result = service.search(keyword, "all", new PageQuery());

        assertEquals("all", result.getType());
        assertEquals(22, result.getTotal());
        assertEquals(5, result.getSize());
        assertEquals(4, result.getGroups().size());
        assertEquals(12, result.getCounts().get("activity"));
        assertEquals(12, result.getGroups().get(0).getTotal());
        assertEquals("/activities/100", result.getGroups().get(0).getItems().get(0).getRoute());
        assertEquals("/questionnaires/200/fill", result.getGroups().get(1).getItems().get(0).getRoute());
        assertEquals("/tasks", result.getGroups().get(2).getItems().get(0).getRoute());
        assertEquals("/reminders", result.getGroups().get(3).getItems().get(0).getRoute());
        assertTrue(result.getGroups().get(0).getItems().get(0).getMeta().contains("执行中"));
    }

    @Test
    void searchSingleTypeUsesPagingOffset() {
        String keyword = "采购";
        when(fullTextIndexInitializer.isReady(anyString())).thenReturn(true);
        when(globalSearchMapper.countTasks(keyword, USER_ID, true)).thenReturn(12L);
        when(globalSearchMapper.searchTasks(keyword, USER_ID, true, 10L, 10)).thenReturn(List.of());

        PageQuery query = new PageQuery();
        query.setPage(2L);
        query.setSize(10L);
        GlobalSearchVO result = service.search(keyword, "task", query);

        assertEquals("task", result.getType());
        assertEquals(12, result.getTotal());
        assertEquals(2, result.getPage());
        assertEquals(1, result.getGroups().size());
        assertEquals("task", result.getGroups().get(0).getType());
        verify(globalSearchMapper).searchTasks(keyword, USER_ID, true, 10L, 10);
        verify(globalSearchMapper, never())
                .searchActivities(anyString(), anyLong(), anyBoolean(), anyBoolean(), anyLong(), anyInt());
    }

    @Test
    void blankKeywordSkipsAllQueries() {
        GlobalSearchVO result = service.search("   ", "all", new PageQuery());

        assertEquals(0, result.getTotal());
        assertTrue(result.getGroups().isEmpty());
        verifyNoInteractions(globalSearchMapper);
    }

    @Test
    void singleCharacterKeywordFallsBackToLike() {
        String keyword = "跑";
        when(fullTextIndexInitializer.isReady("activity")).thenReturn(true);
        when(globalSearchMapper.searchActivities(keyword, USER_ID, false, false, 0L, 10))
                .thenReturn(List.of());

        service.search(keyword, "activity", new PageQuery());

        // ngram 最短 token 为 2，单字必须走 LIKE，fullText 参数应为 false
        verify(globalSearchMapper).searchActivities(keyword, USER_ID, false, false, 0L, 10);
    }

    @Test
    void fullTextZeroResultRetriesWithLike() {
        String keyword = "我们";
        when(fullTextIndexInitializer.isReady("activity")).thenReturn(true);
        when(globalSearchMapper.countActivities(keyword, USER_ID, false, true)).thenReturn(0L);
        when(globalSearchMapper.countActivities(keyword, USER_ID, false, false)).thenReturn(2L);
        when(globalSearchMapper.searchActivities(keyword, USER_ID, false, false, 0L, 10))
                .thenReturn(List.of(new Activity()));

        GlobalSearchVO result = service.search(keyword, "activity", new PageQuery());

        assertEquals(2, result.getTotal());
        // 全文结果为 0 时改用 LIKE 重新计数与取数
        verify(globalSearchMapper).countActivities(keyword, USER_ID, false, false);
        verify(globalSearchMapper).searchActivities(keyword, USER_ID, false, false, 0L, 10);
    }

    @Test
    void skipsModulesWithoutViewPermission() {
        UserContext.setCurrentUser(USER_ID, List.of("member"), List.of("activity:view"));
        when(fullTextIndexInitializer.isReady("activity")).thenReturn(false);
        when(globalSearchMapper.countActivities("活动", USER_ID, false, false)).thenReturn(1L);
        Activity activity = new Activity();
        activity.setId(1L);
        activity.setTitle("活动");
        when(globalSearchMapper.searchActivities("活动", USER_ID, false, false, 0L, 5))
                .thenReturn(List.of(activity));

        GlobalSearchVO result = service.search("活动", "all", new PageQuery());

        assertEquals(1, result.getCounts().size());
        assertTrue(result.getCounts().containsKey("activity"));
        assertEquals(1, result.getTotal());
        verify(globalSearchMapper, never()).countQuestionnaires(anyString(), anyLong(), anyBoolean());
        verify(globalSearchMapper, never()).countTasks(anyString(), anyLong(), anyBoolean());
        verify(globalSearchMapper, never()).countReminders(anyString(), anyLong(), anyBoolean());
    }

    @Test
    void managePermissionRemovesActivityDataScope() {
        UserContext.setCurrentUser(USER_ID, List.of("admin"),
                List.of("activity:view", "activity:manage"));
        when(fullTextIndexInitializer.isReady("activity")).thenReturn(false);
        when(globalSearchMapper.countActivities("活动", USER_ID, true, false)).thenReturn(0L);
        when(globalSearchMapper.searchActivities("活动", USER_ID, true, false, 0L, 10))
                .thenReturn(List.of());

        GlobalSearchVO result = service.search("活动", "activity", new PageQuery());

        assertEquals(0, result.getTotal());
        verify(globalSearchMapper).countActivities("活动", USER_ID, true, false);
        verify(globalSearchMapper).searchActivities("活动", USER_ID, true, false, 0L, 10);
    }

    @Test
    void fullTextIndexNotReadyUsesLikeEvenForLongKeyword() {
        when(fullTextIndexInitializer.isReady("activity")).thenReturn(false);
        when(globalSearchMapper.countActivities("夜跑", USER_ID, false, false)).thenReturn(0L);
        when(globalSearchMapper.searchActivities("夜跑", USER_ID, false, false, 0L, 10))
                .thenReturn(List.of());

        service.search("夜跑", "activity", new PageQuery());

        verify(globalSearchMapper).countActivities("夜跑", USER_ID, false, false);
        verify(globalSearchMapper).searchActivities("夜跑", USER_ID, false, false, 0L, 10);
    }

    @Test
    void statusLabelsCoverAllValuesAndUnknownFallback() {
        List<Integer> statuses = Arrays.asList(null, 0, 1, 2, 3, 4, 5, 9);
        for (Integer status : statuses) {
            assertNotNull(ReflectionTestUtils.invokeMethod(service, "activityStatusLabel", status));
            assertNotNull(ReflectionTestUtils.invokeMethod(service, "questionnaireStatusLabel", status));
            assertNotNull(ReflectionTestUtils.invokeMethod(service, "taskStatusLabel", status));
            assertNotNull(ReflectionTestUtils.invokeMethod(service, "reminderStatusLabel", status));
        }
    }

    @Test
    void taskFullTextZeroResultRetriesLikeAndShowsDeadline() {
        UserContext.setCurrentUser(USER_ID, List.of("member"), List.of("task:view"));
        String keyword = "采购";
        when(fullTextIndexInitializer.isReady("task_assignment")).thenReturn(true);
        when(globalSearchMapper.countTasks(keyword, USER_ID, true)).thenReturn(0L);
        when(globalSearchMapper.countTasks(keyword, USER_ID, false)).thenReturn(2L);
        TaskAssignment task = new TaskAssignment();
        task.setId(1L);
        task.setTitle("采购物资");
        task.setStatus(0);
        task.setDeadline(LocalDateTime.of(2026, 12, 20, 18, 0));
        when(globalSearchMapper.searchTasks(keyword, USER_ID, false, 0L, 10))
                .thenReturn(List.of(task));

        GlobalSearchVO result = service.search(keyword, "task", new PageQuery());

        assertEquals(2, result.getTotal());
        assertEquals("task", result.getGroups().get(0).getType());
        assertTrue(result.getGroups().get(0).getItems().get(0).getMeta().contains("截止"));
        verify(globalSearchMapper).countTasks(keyword, USER_ID, false);
        verify(globalSearchMapper).searchTasks(keyword, USER_ID, false, 0L, 10);
    }

    @Test
    void reminderMetaShowsTriggerTime() {
        String keyword = "提醒";
        when(globalSearchMapper.countReminders(keyword, USER_ID, false)).thenReturn(1L);
        Reminder reminder = new Reminder();
        reminder.setId(4L);
        reminder.setTitle("活动提醒");
        reminder.setStatus(0);
        reminder.setTriggerTime(LocalDateTime.of(2026, 12, 20, 17, 0));
        when(globalSearchMapper.searchReminders(keyword, USER_ID, false, 0L, 10))
                .thenReturn(List.of(reminder));

        GlobalSearchVO result = service.search(keyword, "reminder", new PageQuery());

        assertTrue(result.getGroups().get(0).getItems().get(0).getMeta().contains("触发时间"));
    }

    @Test
    void nullTypeAndPagingFallBackToDefaultsWithoutQuerying() {
        GlobalSearchVO result = service.search("   ", null, null);

        assertEquals("all", result.getType());
        assertEquals(0, result.getTotal());
        verifyNoInteractions(globalSearchMapper, fullTextIndexInitializer);
    }

    @Test
    void unpublishedFeedbackQuestionnaireRoutesToQuestionnaireList() {
        Questionnaire questionnaire = new Questionnaire();
        questionnaire.setId(200L);
        questionnaire.setTitle("活动反馈");
        questionnaire.setStatus(0);
        questionnaire.setType(2);
        when(globalSearchMapper.countQuestionnaires("反馈", USER_ID, false)).thenReturn(1L);
        when(globalSearchMapper.searchQuestionnaires("反馈", USER_ID, false, 0L, 10))
                .thenReturn(List.of(questionnaire));

        GlobalSearchVO result = service.search("反馈", "questionnaire", new PageQuery());

        GlobalSearchVO.Item item = result.getGroups().get(0).getItems().get(0);
        assertEquals("/questionnaires", item.getRoute());
        assertTrue(item.getMeta().contains("活动反馈问卷"));
    }

    @Test
    void nullKeywordAndBlankTypeAreNormalizedWithoutQuerying() {
        GlobalSearchVO result = service.search(null, "   ", null);

        assertEquals("", result.getKeyword());
        assertEquals("all", result.getType());
        assertEquals(0, result.getTotal());
        verifyNoInteractions(globalSearchMapper, fullTextIndexInitializer);
    }
}
