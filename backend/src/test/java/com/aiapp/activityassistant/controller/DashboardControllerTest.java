package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.service.DashboardService;
import com.aiapp.activityassistant.vo.DashboardOverviewVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：数据大屏控制器按当前用户查询。
 */
@ExtendWith(MockitoExtension.class)
class DashboardControllerTest {

    @Mock
    private DashboardService dashboardService;

    private DashboardController controller;

    @BeforeEach
    void setUp() {
        controller = new DashboardController(dashboardService);
        UserContext.setCurrentUser(1L, List.of("member"), List.of("activity:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("大屏概览使用当前登录用户 ID")
    void overviewUsesCurrentUser() {
        DashboardOverviewVO overview = new DashboardOverviewVO();
        when(dashboardService.overview(1L)).thenReturn(overview);

        assertSame(overview, controller.overview().getData());
        verify(dashboardService).overview(1L);
    }
}
