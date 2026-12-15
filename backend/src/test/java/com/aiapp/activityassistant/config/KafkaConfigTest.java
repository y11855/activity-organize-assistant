package com.aiapp.activityassistant.config;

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
    @DisplayName("活动事件与用户行为主题均为 3 分区单副本")
    void declaresTopics() {
        KafkaConfig config = new KafkaConfig();

        NewTopic events = config.activityEventsTopic();
        NewTopic behaviors = config.userBehaviorTopic();

        assertEquals(ActivityEventPublisher.TOPIC, events.name());
        assertEquals(3, events.numPartitions());
        assertEquals(1, events.replicationFactor());
        assertEquals(UserBehaviorPublisher.TOPIC, behaviors.name());
        assertEquals(3, behaviors.numPartitions());
        assertEquals(1, behaviors.replicationFactor());
    }
}
