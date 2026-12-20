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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.Acknowledgment;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：Kafka 活动事件消费、幂等去重、重试与死信。
 */
@ExtendWith(MockitoExtension.class)
class ActivityEventConsumerTest {

    @Mock
    private DashboardService dashboardService;
    @Mock
    private ObjectMapper objectMapper;
    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ValueOperations<String, String> valueOperations;
    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;
    @Mock
    private Acknowledgment acknowledgment;

    private ActivityEventConsumer consumer;

    @BeforeEach
    void setUp() {
        consumer = new ActivityEventConsumer(dashboardService, objectMapper,
                stringRedisTemplate, kafkaTemplate);
        lenient().when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
        lenient().when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(null));
    }

    @Test
    @DisplayName("正常消息会刷新归属人的大屏动态并提交位点")
    void consumesMessageAndRecordsEvent() throws Exception {
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>("activity-events", 0, 12L, "1", "{\"ownerId\":\"1\"}");
        when(objectMapper.readValue(eq(record.value()), any(TypeReference.class)))
                .thenReturn(Map.of("eventId", "e1", "ownerId", "1", "type", "创建活动", "content", "元旦晚会"));
        when(valueOperations.setIfAbsent(eq("mq:event:dedup:e1"), eq("1"), any(Duration.class)))
                .thenReturn(true);

        consumer.onMessage(record, acknowledgment);

        verify(dashboardService).recordEvent(1L, "创建活动", "元旦晚会");
        verify(acknowledgment).acknowledge();
    }

    @Test
    @DisplayName("重复事件只处理一次，直接提交位点")
    void duplicateEventIsSkipped() throws Exception {
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>("activity-events", 0, 13L, "1", "{\"ownerId\":\"1\"}");
        when(objectMapper.readValue(eq(record.value()), any(TypeReference.class)))
                .thenReturn(Map.of("eventId", "e2", "ownerId", "1", "type", "创建活动", "content", "元旦晚会"));
        when(valueOperations.setIfAbsent(eq("mq:event:dedup:e2"), eq("1"), any(Duration.class)))
                .thenReturn(false);

        consumer.onMessage(record, acknowledgment);

        verifyNoInteractions(dashboardService);
        verify(acknowledgment).acknowledge();
    }

    @Test
    @DisplayName("消息解析失败时转入死信并提交位点")
    void badMessageGoesToDeadLetter() throws Exception {
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>("activity-events", 0, 14L, "1", "bad-json");
        when(objectMapper.readValue(eq(record.value()), any(TypeReference.class)))
                .thenThrow(new RuntimeException("bad json"));

        consumer.onMessage(record, acknowledgment);

        verifyNoInteractions(dashboardService);
        verify(kafkaTemplate).send(ActivityEventConsumer.DLQ_TOPIC, "1", "bad-json");
        verify(acknowledgment).acknowledge();
    }

    @Test
    @DisplayName("处理多次失败后释放幂等键并转入死信")
    void failedEventIsRetriedThenDeadLettered() throws Exception {
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>("activity-events", 0, 15L, "1", "{\"ownerId\":\"1\"}");
        when(objectMapper.readValue(eq(record.value()), any(TypeReference.class)))
                .thenReturn(Map.of("eventId", "e3", "ownerId", "1", "type", "创建活动", "content", "元旦晚会"));
        when(valueOperations.setIfAbsent(eq("mq:event:dedup:e3"), eq("1"), any(Duration.class)))
                .thenReturn(true);
        org.mockito.Mockito.doThrow(new RuntimeException("redis down"))
                .when(dashboardService).recordEvent(1L, "创建活动", "元旦晚会");

        consumer.onMessage(record, acknowledgment);

        verify(dashboardService, times(3)).recordEvent(1L, "创建活动", "元旦晚会");
        verify(stringRedisTemplate).delete("mq:event:dedup:e3");
        verify(kafkaTemplate).send(ActivityEventConsumer.DLQ_TOPIC, "1", "{\"ownerId\":\"1\"}");
        verify(acknowledgment).acknowledge();
    }
}
