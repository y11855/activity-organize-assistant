package com.aiapp.activityassistant.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.ApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：启动时全文索引的检测、创建与失败降级。
 */
@ExtendWith(MockitoExtension.class)
class FullTextIndexInitializerTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private FullTextIndexInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new FullTextIndexInitializer(jdbcTemplate);
    }

    @Test
    void existingIndexesAreMarkedReadyWithoutAlter() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), anyString(), anyString()))
                .thenReturn(1);

        initializer.run(mock(ApplicationArguments.class));

        verify(jdbcTemplate, never()).execute(anyString());
        assertTrue(initializer.isReady("activity"));
        assertTrue(initializer.isReady("questionnaire"));
        assertTrue(initializer.isReady("task_assignment"));
        assertTrue(initializer.isReady("reminder"));
    }

    @Test
    void missingIndexesAreCreatedWithNgramParser() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), anyString(), anyString()))
                .thenReturn(0);

        initializer.run(mock(ApplicationArguments.class));

        verify(jdbcTemplate, times(4)).execute(anyString());
        assertTrue(initializer.isReady("activity"));
        assertTrue(initializer.isReady("questionnaire"));
        assertTrue(initializer.isReady("task_assignment"));
        assertTrue(initializer.isReady("reminder"));
    }

    @Test
    void failedAlterFallsBackToLikeWithoutThrowing() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), anyString(), anyString()))
                .thenReturn(0);
        doThrow(new RuntimeException("no DDL permission"))
                .when(jdbcTemplate).execute(anyString());

        initializer.run(mock(ApplicationArguments.class));

        assertFalse(initializer.isReady("activity"));
        assertFalse(initializer.isReady("questionnaire"));
        assertFalse(initializer.isReady("task_assignment"));
        assertFalse(initializer.isReady("reminder"));
    }

    @Test
    void concurrentCreationIsRecognizedAfterAlterFailure() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), anyString(), anyString()))
                .thenReturn(0, 1, 0, 1, 0, 1, 0, 1);
        doThrow(new RuntimeException("duplicate index"))
                .when(jdbcTemplate).execute(anyString());

        initializer.run(mock(ApplicationArguments.class));

        assertTrue(initializer.isReady("activity"));
        assertTrue(initializer.isReady("questionnaire"));
        assertTrue(initializer.isReady("task_assignment"));
        assertTrue(initializer.isReady("reminder"));
    }

    @Test
    void probeFailureDuringAlterFallbackStillDegrades() {
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), anyString(), anyString()))
                .thenReturn(0)
                .thenThrow(new RuntimeException("database unavailable"));
        doThrow(new RuntimeException("no DDL permission"))
                .when(jdbcTemplate).execute(anyString());

        initializer.run(mock(ApplicationArguments.class));

        assertFalse(initializer.isReady("activity"));
        assertFalse(initializer.isReady("questionnaire"));
        assertFalse(initializer.isReady("task_assignment"));
        assertFalse(initializer.isReady("reminder"));
    }
}
