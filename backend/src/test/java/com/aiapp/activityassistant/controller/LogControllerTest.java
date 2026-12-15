package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.dto.LogQuery;
import com.aiapp.activityassistant.service.LogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;

/**
 * 单元测试：日志中心控制器委托。
 */
@ExtendWith(MockitoExtension.class)
class LogControllerTest {

    @Mock
    private LogService logService;

    private LogController controller;

    @BeforeEach
    void setUp() {
        controller = new LogController(logService);
    }

    @Test
    @DisplayName("分页、概览、模块、行为分析与推荐清空均委托 LogService")
    void logEndpointsDelegate() {
        LogQuery query = new LogQuery();

        controller.page(query);
        controller.overview();
        controller.modules();
        controller.behavior(7);
        controller.recommend(10L);
        controller.clear();

        verify(logService).page(query);
        verify(logService).overview();
        verify(logService).modules();
        verify(logService).behavior(7);
        verify(logService).recommend(10L);
        verify(logService).clear();
    }
}
