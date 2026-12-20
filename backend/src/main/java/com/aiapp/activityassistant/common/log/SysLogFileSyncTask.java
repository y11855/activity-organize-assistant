package com.aiapp.activityassistant.common.log;

import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.entity.SysLog;
import com.aiapp.activityassistant.service.LogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * 日志文件同步任务：把 sys-log.log 中的新增行批量写入 sys_log 表。
 *
 * 采集端只负责把日志落盘，落库由本任务异步消费，两段彻底解耦：
 * 数据库变慢或不可用时只会让文件继续增长，不会拖慢业务接口，也不会丢日志；
 * 服务重启后从上次位置继续消费，避免重复入库。
 *
 * 读取位置存放在 Redis，文件因滚动被替换时长度会小于记录位置，此时从头重新消费。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SysLogFileSyncTask {

    /** 操作日志文件路径，需与 logback-spring.xml 中的 SYS_LOG_FILE 保持一致 */
    private static final String LOG_FILE = "logs/sys-log.log";
    /** Redis 中记录读取位置的 key */
    private static final String OFFSET_KEY = "syslog:offset:sys-log";
    /** 单次最多读取的字节数，避免一次读入过大文件占用内存 */
    private static final int MAX_READ_BYTES = 1024 * 1024;

    private final LogService logService;
    private final RedisService redisService;
    private final ObjectMapper objectMapper;

    /** 当前读取位置，-1 表示尚未初始化 */
    private volatile long offset = -1L;

    /**
     * 每 2 秒消费一次。
     *
     * 使用 fixedDelay 而非 fixedRate：上一轮结束后才开始计时，避免任务堆积。
     */
    @Scheduled(fixedDelay = 2000L)
    public void sync() {
        try {
            syncOnce();
        } catch (Exception e) {
            // 旁路逻辑：消费失败只告警，等待下一轮重试，日志仍留在文件里
            log.warn("日志文件入库失败: {}", e.getMessage());
        }
    }

    /** 读取新增行并批量入库，入库成功后才推进读取位置 */
    private void syncOnce() throws Exception {
        Path path = Paths.get(LOG_FILE);
        if (!Files.exists(path)) {
            return;
        }
        try (RandomAccessFile file = new RandomAccessFile(LOG_FILE, "r")) {
            long length = file.length();
            long start = resolveOffset(length);
            if (start >= length) {
                return;
            }
            int size = (int) Math.min(length - start, MAX_READ_BYTES);
            byte[] buffer = new byte[size];
            file.seek(start);
            file.readFully(buffer);

            String text = new String(buffer, StandardCharsets.UTF_8);
            int lastBreak = text.lastIndexOf('\n');
            if (lastBreak < 0) {
                // 最后一行还没写完，留到下一轮整体消费
                return;
            }
            String content = text.substring(0, lastBreak);
            List<SysLog> batch = parse(content);
            if (!batch.isEmpty()) {
                logService.saveAll(batch);
            }
            updateOffset(start + content.getBytes(StandardCharsets.UTF_8).length + 1);
        }
    }

    /** 逐行反序列化；单行损坏只跳过该行，不影响整批 */
    private List<SysLog> parse(String content) {
        List<SysLog> batch = new ArrayList<>();
        for (String line : content.split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            try {
                batch.add(objectMapper.readValue(line, SysLog.class));
            } catch (Exception e) {
                log.warn("跳过无法解析的日志行: {}", e.getMessage());
            }
        }
        return batch;
    }

    /** 首次运行从头消费；文件被滚动替换后长度变小，同样回到开头重新消费 */
    private long resolveOffset(long fileLength) {
        if (offset < 0) {
            offset = readOffset(fileLength);
        }
        if (fileLength < offset) {
            offset = 0;
        }
        return offset;
    }

    private long readOffset(long fileLength) {
        try {
            Object value = redisService.get(OFFSET_KEY);
            if (value != null) {
                long saved = Long.parseLong(String.valueOf(value));
                if (saved <= fileLength) {
                    return saved;
                }
            }
        } catch (Exception e) {
            log.warn("读取日志文件进度失败: {}", e.getMessage());
        }
        return 0;
    }

    private void updateOffset(long value) {
        offset = value;
        try {
            redisService.set(OFFSET_KEY, String.valueOf(value));
        } catch (Exception e) {
            // Redis 不可用时仅保留内存进度，重启后可能重复导入少量日志
            log.warn("记录日志文件进度失败: {}", e.getMessage());
        }
    }
}
