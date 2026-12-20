package com.aiapp.activityassistant.common.mq;

import com.aiapp.activityassistant.service.DashboardService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.concurrent.CompletableFuture;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：活动事件 Kafka 投递与本地降级。
 */
@ExtendWith(MockitoExtension.class)
class ActivityEventPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;
    @Mock
    private ObjectMapper objectMapper;
    @Mock
    private DashboardService dashboardService;

    private ActivityEventPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new ActivityEventPublisher(kafkaTemplate, objectMapper, dashboardService);
    }

    @Test
    @DisplayName("ownerId 为空时直接跳过")
    void nullOwnerIsIgnored() {
        publisher.publish(ActivityEventType.ACTIVITY_CREATED, null, 10L, "内容");

        verifyNoInteractions(kafkaTemplate, objectMapper, dashboardService);
    }

    @Test
    @DisplayName("正常情况下按 ownerId 作为 key 投递事件")
    void publishesToKafka() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenReturn("{\"type\":\"创建活动\"}");
        when(kafkaTemplate.send(eq(ActivityEventPublisher.TOPIC), eq("1"),
                eq("{\"type\":\"创建活动\"}"))).thenReturn(CompletableFuture.completedFuture(null));

        publisher.publish(ActivityEventType.ACTIVITY_CREATED, 1L, 10L, "创建活动内容");

        verify(kafkaTemplate).send(ActivityEventPublisher.TOPIC, "1", "{\"type\":\"创建活动\"}");
        verifyNoInteractions(dashboardService);
    }

    @Test
    @DisplayName("Kafka 发送异常时降级刷新本地大屏")
    void fallsBackToDashboardOnFailure() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenThrow(new RuntimeException("kafka down"));

        publisher.publish(ActivityEventType.ACTIVITY_PUBLISHED, 1L, 10L, "发布活动内容");

        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
        verify(dashboardService).recordEvent(1L, ActivityEventType.ACTIVITY_PUBLISHED.getDescription(),
                "发布活动内容");
    }

    @Test
    @DisplayName("异步投递失败时同样降级刷新本地大屏")
    void fallsBackToDashboardOnAsyncFailure() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenReturn("{\"type\":\"创建活动\"}");
        when(kafkaTemplate.send(eq(ActivityEventPublisher.TOPIC), eq("1"),
                eq("{\"type\":\"创建活动\"}")))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("send failed")));

        publisher.publish(ActivityEventType.ACTIVITY_CREATED, 1L, 10L, "创建活动内容");

        verify(dashboardService).recordEvent(1L, ActivityEventType.ACTIVITY_CREATED.getDescription(),
                "创建活动内容");
    }
}
