package com.aiapp.activityassistant.common.mq;

import com.aiapp.activityassistant.service.DashboardService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：Kafka 活动事件消费与大屏动态写入。
 */
@ExtendWith(MockitoExtension.class)
class ActivityEventConsumerTest {

    @Mock
    private DashboardService dashboardService;
    @Mock
    private ObjectMapper objectMapper;

    private ActivityEventConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new ActivityEventConsumer(dashboardService, objectMapper);
    }

    @Test
    @DisplayName("正常消息会刷新归属人的大屏动态")
    void consumesMessageAndRecordsEvent() throws Exception {
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>("activity-events", 0, 12L, "1", "{\"ownerId\":\"1\"}");
        when(objectMapper.readValue(eq(record.value()), any(TypeReference.class)))
                .thenReturn(Map.of("ownerId", "1", "type", "创建活动", "content", "元旦晚会"));

        consumer.onMessage(record);

        verify(dashboardService).recordEvent(1L, "创建活动", "元旦晚会");
    }

    @Test
    @DisplayName("消息解析失败只记录日志，不抛出异常")
    void badMessageIsSwallowed() throws Exception {
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>("activity-events", 0, 13L, "1", "bad-json");
        when(objectMapper.readValue(eq(record.value()), any(TypeReference.class)))
                .thenThrow(new RuntimeException("bad json"));

        consumer.onMessage(record);

        verifyNoInteractions(dashboardService);
    }
}
