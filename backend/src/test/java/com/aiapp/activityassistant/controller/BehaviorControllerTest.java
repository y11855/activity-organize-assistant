package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.dto.BehaviorReportDTO;
import com.aiapp.activityassistant.service.QuestionnaireService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;

/**
 * 单元测试：用户行为采集控制器委托。
 */
@ExtendWith(MockitoExtension.class)
class BehaviorControllerTest {

    @Mock
    private QuestionnaireService questionnaireService;

    private BehaviorController controller;

    @BeforeEach
    void setUp() {
        controller = new BehaviorController(questionnaireService);
    }

    @Test
    @DisplayName("行为上报委托 QuestionnaireService")
    void reportDelegates() {
        BehaviorReportDTO dto = new BehaviorReportDTO();

        controller.report(dto);

        verify(questionnaireService).reportBehavior(dto);
    }
}
