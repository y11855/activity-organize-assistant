package com.aiapp.activityassistant.common.mq;

import com.aiapp.activityassistant.service.DashboardService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Map;

/**
 * 事件消费者：监听 Kafka 主题，异步刷新大屏缓存并记录实时动态。
 *
 * 可靠性由三处配合保证：
 * 1. 手动提交位点（ack-mode=manual_immediate），处理成功后才 ack；
 * 2. 以事件 ID 做 Redis 幂等去重，重复投递只处理一次；
 * 3. 处理失败有限重试，仍失败的消息转入死信主题，避免阻塞正常消费。
 * 同一消费组内一条消息只会被一个实例消费，天然支持多实例水平扩展。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ActivityEventConsumer {

    /** 死信主题：多次重试仍失败的消息转存到这里，便于排查且不阻塞分区 */
    public static final String DLQ_TOPIC = "activity-events-dlq";

    /** 消费幂等键前缀：同一事件 ID 只处理一次 */
    private static final String DEDUP_KEY_PREFIX = "mq:event:dedup:";
    /** 幂等键保留 1 小时，足以覆盖 Kafka 的重复投递窗口 */
    private static final Duration DEDUP_TTL = Duration.ofHours(1);
    /** 单条消息最多处理次数（含首次） */
    private static final int MAX_ATTEMPTS = 3;

    private final DashboardService dashboardService;
    private final ObjectMapper objectMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final KafkaTemplate<String, String> kafkaTemplate;

    /**
     * 消费事件消息并刷新对应归属人的大屏数据。
     *
     * @param record Kafka 消息
     * @param ack    手动提交位点，处理完成或转入死信后调用
     */
    @KafkaListener(topics = ActivityEventPublisher.TOPIC)
    public void onMessage(ConsumerRecord<String, String> record, Acknowledgment ack) {
        // 1. 解析消息；坏消息直接转死信并提交位点，避免反复阻塞分区
        Map<String, String> value;
        Long ownerId;
        try {
            value = objectMapper.readValue(record.value(), new TypeReference<Map<String, String>>() {
            });
            ownerId = Long.valueOf(String.valueOf(value.get("ownerId")));
        } catch (Exception e) {
            log.warn("[事件] 消息解析失败，转入死信 partition={}, offset={}",
                    record.partition(), record.offset(), e);
            toDeadLetter(record);
            ack.acknowledge();
            return;
        }

        // 2. 幂等去重：同一事件被重复投递时直接跳过
        String dedupKey = dedupKey(record, value);
        if (!claim(dedupKey)) {
            log.info("[事件] 重复消息已跳过 partition={}, offset={}", record.partition(), record.offset());
            ack.acknowledge();
            return;
        }

        // 3. 有限重试：处理失败重试 MAX_ATTEMPTS 次，仍失败转死信，避免无限重投
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                dashboardService.recordEvent(ownerId,
                        String.valueOf(value.get("type")),
                        String.valueOf(value.get("content")));
                ack.acknowledge();
                return;
            } catch (Exception e) {
                log.warn("[事件] 处理失败 attempt={} partition={}, offset={}",
                        attempt, record.partition(), record.offset(), e);
            }
        }
        // 已确认无法处理：释放幂等键后转死信，方便人工排查与重放
        release(dedupKey);
        log.error("[事件] 多次处理失败，转入死信 partition={}, offset={}",
                record.partition(), record.offset());
        toDeadLetter(record);
        ack.acknowledge();
    }

    /**
     * 生成幂等键：优先使用事件 ID；旧格式消息缺少事件 ID 时退回分区与位点组合。
     */
    private String dedupKey(ConsumerRecord<String, String> record, Map<String, String> value) {
        String eventId = value.get("eventId");
        if (eventId == null || eventId.isBlank()) {
            return DEDUP_KEY_PREFIX + record.topic() + ":" + record.partition() + ":" + record.offset();
        }
        return DEDUP_KEY_PREFIX + eventId;
    }

    /**
     * 抢占幂等键：SETNX 成功说明首次处理，失败说明该事件已处理过。
     *
     * Redis 不可用时放行本条消息，优先保证不丢事件，重复风险由大屏数据 TTL 兜底。
     */
    private boolean claim(String key) {
        try {
            return Boolean.TRUE.equals(stringRedisTemplate.opsForValue().setIfAbsent(key, "1", DEDUP_TTL));
        } catch (Exception e) {
            log.warn("[事件] 幂等键写入失败，放行本条消息", e);
            return true;
        }
    }

    /** 释放幂等键，让转死信前的失败事件仍可被重放 */
    private void release(String key) {
        try {
            stringRedisTemplate.delete(key);
        } catch (Exception e) {
            log.warn("[事件] 幂等键释放失败", e);
        }
    }

    /** 把无法处理的消息原样转发到死信主题；死信投递失败只记日志，不阻塞位点提交 */
    private void toDeadLetter(ConsumerRecord<String, String> record) {
        try {
            kafkaTemplate.send(DLQ_TOPIC, record.key(), record.value())
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.error("[事件] 死信投递失败 partition={}, offset={}",
                                    record.partition(), record.offset(), ex);
                        }
                    });
        } catch (Exception e) {
            log.error("[事件] 死信投递异常 partition={}, offset={}",
                    record.partition(), record.offset(), e);
        }
    }
}
