package com.aiapp.activityassistant.common.mq;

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
 * 单元测试：用户行为 Kafka 上报。
 */
@ExtendWith(MockitoExtension.class)
class UserBehaviorPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;
    @Mock
    private ObjectMapper objectMapper;

    private UserBehaviorPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new UserBehaviorPublisher(kafkaTemplate, objectMapper);
    }

    @Test
    @DisplayName("未登录用户直接跳过上报")
    void nullUserIsIgnored() {
        publisher.publish(null, 1L, 2L, "sports", UserBehaviorPublisher.TYPE_VIEW, 30);

        verifyNoInteractions(kafkaTemplate, objectMapper);
    }

    @Test
    @DisplayName("行为事件按 userId 作为 key 投递")
    void publishesBehavior() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenReturn("{\"type\":\"view\"}");
        when(kafkaTemplate.send(eq(UserBehaviorPublisher.TOPIC), eq("1"),
                eq("{\"type\":\"view\"}"))).thenReturn(CompletableFuture.completedFuture(null));

        publisher.publish(1L, 2L, 3L, "sports", UserBehaviorPublisher.TYPE_VIEW, 30);

        verify(kafkaTemplate).send(UserBehaviorPublisher.TOPIC, "1", "{\"type\":\"view\"}");
    }

    @Test
    @DisplayName("Kafka 异常时丢弃本次行为，不影响主流程")
    void swallowsKafkaFailure() throws Exception {
        when(objectMapper.writeValueAsString(any())).thenThrow(new RuntimeException("kafka down"));

        publisher.publish(1L, 2L, 3L, "sports", UserBehaviorPublisher.TYPE_LIKE, null);

        verify(kafkaTemplate, never()).send(anyString(), anyString(), anyString());
    }
}
