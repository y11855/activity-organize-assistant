package com.aiapp.activityassistant.config;

import com.aiapp.activityassistant.common.mq.ActivityEventConsumer;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.UserBehaviorPublisher;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 单元测试：Kafka 主题分区与副本配置。
 */
class KafkaConfigTest {

    @Test
    @DisplayName("活动事件、用户行为与死信主题均为 3 分区单副本")
    void declaresTopics() {
        KafkaConfig config = new KafkaConfig();

        NewTopic events = config.activityEventsTopic();
        NewTopic behaviors = config.userBehaviorTopic();
        NewTopic deadLetters = config.activityEventsDlqTopic();

        assertEquals(ActivityEventPublisher.TOPIC, events.name());
        assertEquals(3, events.numPartitions());
        assertEquals(1, events.replicationFactor());
        assertEquals(UserBehaviorPublisher.TOPIC, behaviors.name());
        assertEquals(3, behaviors.numPartitions());
        assertEquals(1, behaviors.replicationFactor());
        assertEquals(ActivityEventConsumer.DLQ_TOPIC, deadLetters.name());
        assertEquals(3, deadLetters.numPartitions());
        assertEquals(1, deadLetters.replicationFactor());
    }
}
