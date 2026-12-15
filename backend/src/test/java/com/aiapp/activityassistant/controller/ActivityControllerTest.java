package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.dto.ActivityGenerateDTO;
import com.aiapp.activityassistant.dto.ActivitySaveDTO;
import com.aiapp.activityassistant.service.ActivitySearchService;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.vo.ActivityDraftVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：活动控制器各接口委托。
 */
@ExtendWith(MockitoExtension.class)
class ActivityControllerTest {

    @Mock
    private ActivityService activityService;
    @Mock
    private ActivitySearchService activitySearchService;

    private ActivityController controller;

    @BeforeEach
    void setUp() {
        controller = new ActivityController(activityService, activitySearchService);
    }

    @Test
    @DisplayName("创建、查询、草稿与发布接口均委托 ActivityService")
    void activityEndpointsDelegate() {
        PageQuery query = new PageQuery();
        ActivitySaveDTO save = new ActivitySaveDTO();
        ActivityGenerateDTO options = new ActivityGenerateDTO();
        ActivityDraftVO draft = new ActivityDraftVO();
        when(activityService.create(save)).thenReturn(99L);
        when(activityService.confirmTasks(1L)).thenReturn(2);

        assertEquals(99L, controller.create(save).getData());
        controller.listMine(query);
        controller.listParticipated(query);
        controller.search("关键词", query);
        controller.detail(1L);
        controller.cancel(1L, false);
        controller.generate(1L, options);
        controller.draft(1L);
        controller.updateDraft(1L, draft);
        controller.publish(1L);
        controller.review(1L);
        assertEquals(2, controller.confirmTasks(1L).getData());

        verify(activityService).create(save);
        verify(activityService).listMine(query);
        verify(activityService).listParticipated(query);
        verify(activitySearchService).search("关键词", query);
        verify(activityService).detail(1L);
        verify(activityService).cancel(1L, false);
        verify(activityService).generate(1L, options);
        verify(activityService).draft(1L);
        verify(activityService).updateDraft(1L, draft);
        verify(activityService).publish(1L);
        verify(activityService).generateReview(1L);
        verify(activityService).confirmTasks(1L);
    }
}
