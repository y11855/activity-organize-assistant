package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.QuestionnaireSaveDTO;
import com.aiapp.activityassistant.dto.ResponseSubmitDTO;
import com.aiapp.activityassistant.service.QuestionnaireService;
import com.aiapp.activityassistant.vo.QuestionnaireVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：问卷控制器各接口委托与导出响应头。
 */
@ExtendWith(MockitoExtension.class)
class QuestionnaireControllerTest {

    @Mock
    private QuestionnaireService questionnaireService;

    private QuestionnaireController controller;

    @BeforeEach
    void setUp() {
        controller = new QuestionnaireController(questionnaireService);
    }

    @Test
    @DisplayName("问卷 CRUD 与列表、点赞、报名接口均委托 QuestionnaireService")
    void allEndpointsDelegate() {
        PageQuery query = new PageQuery();
        QuestionnaireSaveDTO save = new QuestionnaireSaveDTO();
        ResponseSubmitDTO submit = new ResponseSubmitDTO();
        PageVO<QuestionnaireVO> page = PageVO.of(List.of(), 0L, 1L, 10L);
        when(questionnaireService.generate(10L)).thenReturn(5L);
        when(questionnaireService.listMine(query, 1)).thenReturn(page);
        when(questionnaireService.listPublished(query)).thenReturn(page);
        when(questionnaireService.listRegistered(query, 1)).thenReturn(page);
        when(questionnaireService.listLiked(query)).thenReturn(page);
        when(questionnaireService.listRecommended(query)).thenReturn(page);
        QuestionnaireVO detail = new QuestionnaireVO();
        when(questionnaireService.detail(1L)).thenReturn(detail);

        assertEquals(5L, controller.generate(10L).getData());
        controller.listByActivity(10L);
        controller.publish(1L);
        controller.close(1L);
        controller.update(1L, save);
        controller.listMine(query, 1);
        controller.listPublished(query);
        controller.listRegistered(query, 1);
        controller.listLiked(query);
        controller.listRecommended(query);
        controller.like(1L);
        controller.unlike(1L);
        assertEquals(detail, controller.detail(1L).getData());
        controller.submitResponse(1L, submit);
        controller.listResponses(1L, 1);
        controller.statistics(1L);

        verify(questionnaireService).listByActivity(10L);
        verify(questionnaireService).publish(1L);
        verify(questionnaireService).close(1L);
        verify(questionnaireService).update(1L, save);
        verify(questionnaireService).like(1L);
        verify(questionnaireService).unlike(1L);
        verify(questionnaireService).submitResponse(1L, submit);
        verify(questionnaireService).listResponses(1L, 1);
        verify(questionnaireService).statistics(1L);
    }

    @Test
    @DisplayName("导出报名 Excel 返回附件头与字节流")
    void exportReturnsAttachment() {
        byte[] data = new byte[]{1, 2, 3};
        when(questionnaireService.exportResponses(1L)).thenReturn(data);

        ResponseEntity<byte[]> response = controller.exportResponses(1L);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertArrayEquals(data, response.getBody());
        assertTrue(response.getHeaders().getContentDisposition().toString().contains("attachment"));
    }
}
