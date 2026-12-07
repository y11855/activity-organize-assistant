package com.aiapp.activityassistant.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 启动时准备 MySQL 全文索引。
 *
 * <p>全局搜索优先使用 FULLTEXT + ngram 分词（支持中文），索引不存在时自动创建；
 * 如果数据库账号没有 DDL 权限、或不是支持 ngram 的 MySQL 8，则记录告警并让业务层回退 LIKE，
 * 不影响功能可用性。</p>
 *
 * <p>索引列必须与 {@code GlobalSearchMapper.xml} 中 MATCH 的列完全一致，修改时需同步。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class FullTextIndexInitializer implements ApplicationRunner {

    /** 单个索引定义：表名、索引名、参与分词的列 */
    private record IndexSpec(String table, String index, String columns) {
    }

    private static final List<IndexSpec> SPECS = List.of(
            new IndexSpec("activity", "ft_global_activity",
                    "title, description, introduction, location"),
            new IndexSpec("questionnaire", "ft_global_questionnaire",
                    "title, description"),
            new IndexSpec("task_assignment", "ft_global_task",
                    "title, description, assignee_name"),
            new IndexSpec("reminder", "ft_global_reminder",
                    "title, content")
    );

    private final JdbcTemplate jdbcTemplate;

    /** 已确认可用的全文索引表名；业务层据此决定走 MATCH 还是 LIKE */
    private final Set<String> readyTables = ConcurrentHashMap.newKeySet();

    /**
     * 应用启动后逐个检查并创建全文索引。
     */
    @Override
    public void run(ApplicationArguments args) {
        for (IndexSpec spec : SPECS) {
            try {
                if (indexExists(spec)) {
                    readyTables.add(spec.table());
                    continue;
                }
                // 表名/索引名/列名均来自上方常量，不存在外部输入拼接
                String ddl = "ALTER TABLE `" + spec.table() + "`"
                        + " ADD FULLTEXT INDEX `" + spec.index() + "`"
                        + " (" + spec.columns() + ") WITH PARSER ngram";
                jdbcTemplate.execute(ddl);
                readyTables.add(spec.table());
                log.info("[搜索] 已创建全文索引 {}.{}，全局搜索将使用 MATCH 查询", spec.table(), spec.index());
            } catch (Exception e) {
                // 多实例同时启动时可能被另一个实例抢先创建，二次确认后再决定是否降级
                if (safeIndexExists(spec)) {
                    readyTables.add(spec.table());
                    log.info("[搜索] 全文索引已存在 {}.{}，全局搜索将使用 MATCH 查询", spec.table(), spec.index());
                } else {
                    log.warn("[搜索] 无法创建全文索引 {}.{}，将回退 LIKE 查询: {}",
                            spec.table(), spec.index(), e.getMessage());
                }
            }
        }
    }

    /**
     * 查询 information_schema 判断索引是否已存在，避免重复执行 ALTER。
     */
    private boolean indexExists(IndexSpec spec) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.statistics "
                        + "WHERE table_schema = DATABASE() AND table_name = ? AND index_name = ?",
                Integer.class, spec.table(), spec.index());
        return count != null && count > 0;
    }

    /**
     * 异常路径下的索引探测：探测本身失败时按「不可用」处理，让业务层安全降级。
     */
    private boolean safeIndexExists(IndexSpec spec) {
        try {
            return indexExists(spec);
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * 指定表的全文索引是否已就绪。
     */
    public boolean isReady(String table) {
        return readyTables.contains(table);
    }
}
