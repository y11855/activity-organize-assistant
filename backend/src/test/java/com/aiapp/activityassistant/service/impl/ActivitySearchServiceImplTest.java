package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ActivityDoc;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.vo.ActivitySearchVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.query.Query;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：活动搜索的 ES 索引维护与 MySQL 降级查询。
 */
@ExtendWith(MockitoExtension.class)
class ActivitySearchServiceImplTest {

    @Mock
    private ElasticsearchOperations elasticsearchOperations;
    @Mock
    private ActivityMapper activityMapper;
    @Mock
    private QuestionnaireMapper questionnaireMapper;

    private ActivitySearchServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ActivitySearchServiceImpl(elasticsearchOperations, activityMapper, questionnaireMapper);
    }

    @Test
    @DisplayName("空关键词直接返回空分页，不访问 ES 和数据库")
    void emptyKeywordReturnsEmptyPage() {
        PageVO<ActivitySearchVO> result = service.search("   ", new PageQuery());

        assertEquals(0, result.getTotal());
        assertEquals(0, result.getRecords().size());
        verifyNoInteractions(elasticsearchOperations, activityMapper, questionnaireMapper);
    }

    @Test
    @DisplayName("ES 异常时回退数据库查询并补全报名问卷封面")
    void esFailureFallsBackToDatabase() {
        when(elasticsearchOperations.search(any(Query.class), eq(ActivityDoc.class)))
                .thenThrow(new RuntimeException("ES down"));
        Activity activity = activity(1L, "荧光夜跑");
        Page<Activity> page = new Page<>(1, 10);
        page.setRecords(List.of(activity));
        page.setTotal(1);
        when(activityMapper.selectPage(any(Page.class), any())).thenReturn(page);

        Questionnaire questionnaire = new Questionnaire();
        questionnaire.setId(5L);
        questionnaire.setActivityId(1L);
        questionnaire.setCoverImage("/cover.png");
        when(questionnaireMapper.selectList(any())).thenReturn(List.of(questionnaire));

        PageVO<ActivitySearchVO> result = service.search("夜跑", new PageQuery());

        assertEquals(1, result.getTotal());
        ActivitySearchVO vo = result.getRecords().get(0);
        assertEquals("荧光夜跑", vo.getTitle());
        assertEquals("运动", vo.getTagName());
        assertEquals(5L, vo.getQuestionnaireId());
        assertEquals("/cover.png", vo.getCoverImage());
    }

    @Test
    @DisplayName("执行中的活动写入 ES 索引并补标签名")
    void indexingRunningActivitySavesDocument() {
        Activity activity = activity(1L, "荧光夜跑");
        activity.setTag("sports");

        service.index(activity);

        org.mockito.ArgumentCaptor<ActivityDoc> captor =
                org.mockito.ArgumentCaptor.forClass(ActivityDoc.class);
        verify(elasticsearchOperations).save(captor.capture());
        ActivityDoc doc = captor.getValue();
        assertEquals(1L, doc.getId());
        assertEquals("荧光夜跑", doc.getTitle());
        assertEquals("荧光夜跑", doc.getTitlePinyin());
        assertEquals("运动", doc.getTagName());
        verify(elasticsearchOperations, never()).delete(any(String.class), eq(ActivityDoc.class));
    }

    @Test
    @DisplayName("非执行中活动不写索引，改为删除旧索引")
    void indexingNonRunningActivityDeletesDocument() {
        Activity activity = activity(1L, "已取消活动");
        activity.setStatus(4);

        service.index(activity);

        verify(elasticsearchOperations).delete("1", ActivityDoc.class);
        verify(elasticsearchOperations, never()).save(any(ActivityDoc.class));
    }

    @Test
    @DisplayName("索引写入失败只告警，不影响活动主流程")
    void indexingFailureIsSwallowed() {
        Activity activity = activity(1L, "荧光夜跑");
        doThrow(new RuntimeException("ES down")).when(elasticsearchOperations).save(any(ActivityDoc.class));

        service.index(activity);

        verify(elasticsearchOperations).save(any(ActivityDoc.class));
    }

    @Test
    @DisplayName("删除索引异常被吞掉")
    void deleteFailureIsSwallowed() {
        doThrow(new RuntimeException("ES down")).when(elasticsearchOperations)
                .delete("5", ActivityDoc.class);

        service.delete(5L);

        verify(elasticsearchOperations).delete("5", ActivityDoc.class);
    }

    @Test
    @DisplayName("全量重建索引：删除旧索引、重建映射并灌入执行中活动")
    void rebuildDeletesAndRecreatesIndex() {
        IndexOperations indexOps = org.mockito.Mockito.mock(IndexOperations.class);
        when(elasticsearchOperations.indexOps(ActivityDoc.class)).thenReturn(indexOps);
        when(indexOps.exists()).thenReturn(true);
        when(activityMapper.selectList(any())).thenReturn(List.of(activity(1L, "荧光夜跑")));

        int count = service.rebuild();

        assertEquals(1, count);
        verify(indexOps).delete();
        verify(indexOps).createWithMapping();
        verify(elasticsearchOperations).save(any(Iterable.class));
    }

    @Test
    @DisplayName("重建索引时 ES 不可用返回 0")
    void rebuildFailureReturnsZero() {
        when(elasticsearchOperations.indexOps(ActivityDoc.class))
                .thenThrow(new RuntimeException("ES down"));

        int count = service.rebuild();

        assertEquals(0, count);
        verifyNoInteractions(activityMapper);
    }

    private Activity activity(Long id, String title) {
        Activity activity = new Activity();
        activity.setId(id);
        activity.setTitle(title);
        activity.setDescription("活动描述");
        activity.setIntroduction("活动介绍");
        activity.setLocation("操场");
        activity.setTag("sports");
        activity.setStatus(2);
        return activity;
    }
}
