package com.aiapp.activityassistant.tool;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.IdempotentKeyGenerator;
import com.aiapp.activityassistant.entity.ToolCallLog;
import com.aiapp.activityassistant.mapper.ToolCallLogMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：工具调度器的 Redis/DB 幂等、执行锁与失败重试。
 */
@ExtendWith(MockitoExtension.class)
class ToolDispatcherTest {

    private static final String RESULT_KEY_PREFIX = "idem:tool:result:";
    private static final String LOCK_KEY_PREFIX = "idem:tool:lock:";
    private static final Map<String, Object> PARAMS = Map.of("message", "hello");

    @Mock
    private ToolCallLogMapper toolCallLogMapper;
    @Mock
    private RedisService redisService;

    private final IdempotentKeyGenerator keyGenerator = new IdempotentKeyGenerator();

    @Test
    @DisplayName("Redis 命中成功缓存时直接返回，不再执行工具")
    void redisHitReturnsCachedResult() {
        StubTool tool = new StubTool("echo", ToolResult.ok("fresh"));
        ToolDispatcher dispatcher = dispatcherWith(tool, 3);
        String key = key("echo");
        when(redisService.get(RESULT_KEY_PREFIX + key)).thenReturn("cached");

        ToolResult result = dispatcher.dispatch(1L, "echo", PARAMS);

        assertTrue(result.isSuccess());
        assertEquals("cached", result.getData());
        assertEquals(0, tool.calls.get());
        verifyNoInteractions(toolCallLogMapper);
        verify(redisService, never()).setIfAbsent(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("Redis 未命中但数据库有成功记录时回填 Redis")
    void dbHitBackfillsRedis() {
        StubTool tool = new StubTool("echo", ToolResult.ok("fresh"));
        ToolDispatcher dispatcher = dispatcherWith(tool, 3);
        String key = key("echo");
        ToolCallLog log = new ToolCallLog();
        log.setResult("db-result");
        when(toolCallLogMapper.selectOne(any())).thenReturn(log);

        ToolResult result = dispatcher.dispatch(1L, "echo", PARAMS);

        assertEquals("db-result", result.getData());
        verify(redisService).set(RESULT_KEY_PREFIX + key, "db-result", Duration.ofHours(24));
        assertEquals(0, tool.calls.get());
        verify(toolCallLogMapper, never()).insert(any(ToolCallLog.class));
    }

    @Test
    @DisplayName("未知工具直接抛 TOOL_CALL_ERROR")
    void unknownToolIsRejected() {
        ToolDispatcher dispatcher = dispatcherWith(new StubTool("echo", ToolResult.ok("ok")), 3);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> dispatcher.dispatch(1L, "missing", PARAMS));

        assertEquals(ResultCode.TOOL_CALL_ERROR.getCode(), exception.getCode());
        verify(redisService, never()).setIfAbsent(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("并发抢占失败时返回处理中提示")
    void lockNotAcquiredReturnsProcessingMessage() {
        ToolDispatcher dispatcher = dispatcherWith(new StubTool("echo", ToolResult.ok("ok")), 3);
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(false);

        ToolResult result = dispatcher.dispatch(1L, "echo", PARAMS);

        assertTrue(result.isSuccess());
        assertEquals("任务正在处理中，请勿重复触发", result.getData());
        verify(toolCallLogMapper, never()).insert(any(ToolCallLog.class));
    }

    @Test
    @DisplayName("工具首次成功时记录日志、缓存结果并释放执行锁")
    void successfulDispatchLogsAndCachesResult() {
        ToolDispatcher dispatcher = dispatcherWith(new StubTool("echo", ToolResult.ok("ok-data")), 3);
        String key = key("echo");
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);

        ToolResult result = dispatcher.dispatch(7L, "echo", PARAMS);

        assertEquals("ok-data", result.getData());
        ArgumentCaptor<ToolCallLog> inserted = ArgumentCaptor.forClass(ToolCallLog.class);
        verify(toolCallLogMapper).insert(inserted.capture());
        assertEquals("echo", inserted.getValue().getToolName());
        assertEquals(7L, inserted.getValue().getActivityId());

        ArgumentCaptor<ToolCallLog> updated = ArgumentCaptor.forClass(ToolCallLog.class);
        verify(toolCallLogMapper).updateById(updated.capture());
        assertEquals(1, updated.getValue().getStatus());
        assertEquals("ok-data", updated.getValue().getResult());
        verify(redisService).set(RESULT_KEY_PREFIX + key, "ok-data", Duration.ofHours(24));
        verify(redisService).delete(LOCK_KEY_PREFIX + key);
    }

    @Test
    @DisplayName("第一次失败后重试成功，记录实际重试次数")
    void retryThenSuccessRecordsAttemptCount() {
        ToolDispatcher dispatcher = dispatcherWith(
                new StubTool("echo", ToolResult.fail("temporary"), ToolResult.ok("ok-after-retry")), 3);
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);

        ToolResult result = dispatcher.dispatch(1L, "echo", PARAMS);

        assertEquals("ok-after-retry", result.getData());
        ArgumentCaptor<ToolCallLog> updated = ArgumentCaptor.forClass(ToolCallLog.class);
        verify(toolCallLogMapper).updateById(updated.capture());
        assertEquals(1, updated.getValue().getRetryCount());
        verify(redisService).delete(LOCK_KEY_PREFIX + key("echo"));
    }

    @Test
    @DisplayName("重试耗尽后记录失败日志并抛 TOOL_RETRY_EXHAUSTED")
    void retryExhaustedThrowsAndMarksFailed() {
        ToolDispatcher dispatcher = dispatcherWith(new StubTool("echo", ToolResult.fail("boom")), 2);
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> dispatcher.dispatch(1L, "echo", PARAMS));

        assertEquals(ResultCode.TOOL_RETRY_EXHAUSTED.getCode(), exception.getCode());
        ArgumentCaptor<ToolCallLog> updated = ArgumentCaptor.forClass(ToolCallLog.class);
        verify(toolCallLogMapper).updateById(updated.capture());
        assertEquals(2, updated.getValue().getStatus());
        assertEquals(2, updated.getValue().getRetryCount());
        assertEquals("boom", updated.getValue().getErrorMessage());
        verify(redisService).delete(LOCK_KEY_PREFIX + key("echo"));
    }

    @Test
    @DisplayName("工具执行抛异常时按重试次数重试并记录最后一次异常")
    void thrownExceptionIsRetriedAndRecorded() {
        Tool throwing = new Tool() {
            @Override
            public String name() {
                return "boom";
            }

            @Override
            public ToolResult execute(Map<String, Object> params) {
                throw new IllegalStateException("tool exploded");
            }
        };
        ToolDispatcher dispatcher = dispatcherWith(throwing, 2);
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> dispatcher.dispatch(1L, "boom", PARAMS));

        assertEquals(ResultCode.TOOL_RETRY_EXHAUSTED.getCode(), exception.getCode());
        ArgumentCaptor<ToolCallLog> updated = ArgumentCaptor.forClass(ToolCallLog.class);
        verify(toolCallLogMapper).updateById(updated.capture());
        assertEquals(2, updated.getValue().getStatus());
        assertEquals("tool exploded", updated.getValue().getErrorMessage());
    }

    @Test
    @DisplayName("重试等待被中断时恢复中断标记并继续结束流程")
    void interruptedRetryPreservesInterruptFlag() {
        ToolDispatcher dispatcher = dispatcherWith(new StubTool("echo", ToolResult.fail("boom")), 2);
        ReflectionTestUtils.setField(dispatcher, "retryInterval", 60_000L);
        when(redisService.setIfAbsent(anyString(), anyString(), any())).thenReturn(true);
        Thread.currentThread().interrupt();
        try {
            assertThrows(BusinessException.class, () -> dispatcher.dispatch(1L, "echo", PARAMS));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    private ToolDispatcher dispatcherWith(Tool tool, int retryCount) {
        ToolDispatcher dispatcher = new ToolDispatcher(toolCallLogMapper, keyGenerator,
                redisService, List.of(tool));
        ReflectionTestUtils.setField(dispatcher, "retryCount", retryCount);
        ReflectionTestUtils.setField(dispatcher, "retryInterval", 0L);
        return dispatcher;
    }

    private String key(String toolName) {
        return keyGenerator.generate(toolName, PARAMS.toString());
    }

    /** 可配置返回序列的测试工具；只有 1 个结果时每次调用都返回它 */
    private static class StubTool implements Tool {

        private final String name;
        private final Deque<ToolResult> results;
        private final AtomicInteger calls = new AtomicInteger();

        StubTool(String name, ToolResult... results) {
            this.name = name;
            this.results = new ArrayDeque<>(List.of(results));
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public ToolResult execute(Map<String, Object> params) {
            calls.incrementAndGet();
            return results.size() > 1 ? results.poll() : results.peek();
        }
    }
}
