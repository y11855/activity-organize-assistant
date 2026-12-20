package com.aiapp.activityassistant.config;

import com.aiapp.activityassistant.common.mq.ActivityEventConsumer;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.UserBehaviorPublisher;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Kafka 主题声明：启动时自动创建事件主题。
 * 3 分区按 ownerId 散列，保证同一用户的大屏动态有序；单副本适配单机开发环境。
 */
@Configuration
public class KafkaConfig {

    /**
     * 活动事件主题：分区数与消费端逻辑一致，单副本仅适用于单机开发，生产需提高副本数。
     */
    @Bean
    public NewTopic activityEventsTopic() {
        return TopicBuilder.name(ActivityEventPublisher.TOPIC)
                .partitions(3)
                .replicas(1)
                .build();
    }

    /**
     * 用户行为主题：Flink 作业消费后聚合兴趣得分，分区数与事件主题保持一致
     */
    @Bean
    public NewTopic userBehaviorTopic() {
        return TopicBuilder.name(UserBehaviorPublisher.TOPIC)
                .partitions(3)
                .replicas(1)
                .build();
    }

    /**
     * 活动事件死信主题：多次重试仍失败的消息转存到这里，便于排查并避免阻塞正常消费。
     */
    @Bean
    public NewTopic activityEventsDlqTopic() {
        return TopicBuilder.name(ActivityEventConsumer.DLQ_TOPIC)
                .partitions(3)
                .replicas(1)
                .build();
    }
}
