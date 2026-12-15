package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.service.GlobalSearchService;
import com.aiapp.activityassistant.vo.GlobalSearchVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：全局搜索控制器委托。
 */
@ExtendWith(MockitoExtension.class)
class SearchControllerTest {

    @Mock
    private GlobalSearchService globalSearchService;

    private SearchController controller;

    @BeforeEach
    void setUp() {
        controller = new SearchController(globalSearchService);
    }

    @Test
    @DisplayName("搜索参数原样委托 GlobalSearchService")
    void searchDelegates() {
        PageQuery query = new PageQuery();
        GlobalSearchVO result = new GlobalSearchVO();
        when(globalSearchService.search("夜跑", "activity", query)).thenReturn(result);

        assertSame(result, controller.search("夜跑", "activity", query).getData());
        verify(globalSearchService).search("夜跑", "activity", query);
    }
}
