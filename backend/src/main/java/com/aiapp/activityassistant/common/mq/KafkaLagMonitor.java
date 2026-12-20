package com.aiapp.activityassistant.common.mq;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 消费积压监控：定期统计活动事件消费组的 lag，超过阈值时告警。
 *
 * 积压治理除了「限量拉取 + 并发消费 + 死信兜底」，还需要能及时发现消费跟不上；
 * Kafka 未启动或统计失败时只记录 debug 日志，不影响业务与启动。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KafkaLagMonitor {

    /** 与 application.yml 中的消费组保持一致 */
    private static final String GROUP_ID = "activity-assistant-dashboard";
    /** 积压告警阈值：超过该条数说明消费能力不足，需要扩容或排查 */
    private static final long LAG_THRESHOLD = 1000;

    private final KafkaProperties kafkaProperties;
    private AdminClient adminClient;

    /** 创建 AdminClient 连接 Kafka 元数据；创建本身不建立网络连接 */
    @PostConstruct
    void init() {
        Map<String, Object> props = new HashMap<>();
        props.put(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaProperties.getBootstrapServers());
        props.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 3000);
        props.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 3000);
        adminClient = AdminClient.create(props);
    }

    /** 每分钟统计一次各分区积压，超过阈值输出告警日志 */
    @Scheduled(fixedDelay = 60000)
    public void checkLag() {
        try {
            //消费组已提交位点
            Map<TopicPartition, OffsetAndMetadata> committed = adminClient
                    .listConsumerGroupOffsets(GROUP_ID)
                    .partitionsToOffsetAndMetadata()
                    .get(5, TimeUnit.SECONDS);
            //最新位点
            Map<TopicPartition, OffsetSpec> request = new HashMap<>();
            committed.keySet().forEach(topicPartition -> request.put(topicPartition, OffsetSpec.latest()));
            Map<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> latest = adminClient
                    .listOffsets(request).all().get(5, TimeUnit.SECONDS);
            //lag = 最新位点 - 已提交位点，取最大值（避免负数）
            //lag 表示消费能力不足，需要扩容或排查
            //lag 超过阈值时，告警
            long lag = 0;
            for (Map.Entry<TopicPartition, ListOffsetsResult.ListOffsetsResultInfo> entry : latest.entrySet()) {
                OffsetAndMetadata offset = committed.get(entry.getKey());
                if (offset == null) {
                    continue;
                }
                //计算当前分区的 lag
                lag += Math.max(0, entry.getValue().offset() - offset.offset());
            }
            if (lag > LAG_THRESHOLD) {
                log.warn("[事件] 消费积压偏高 group={}, lag={}", GROUP_ID, lag);
            }
        } catch (Exception e) {
            // Kafka 未启动或消费组尚未提交位点时属正常情况，只记 debug
            log.debug("[事件] 消费积压统计失败：{}", e.getMessage());
        }
    }
    //关闭 AdminClient 连接 Kafka 元数据，释放资源
    @PreDestroy
    void close() {
        if (adminClient != null) {
            adminClient.close();
        }
    }
}
