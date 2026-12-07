package com.aiapp.activityassistant.mapper;

import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.Reminder;
import com.aiapp.activityassistant.entity.TaskAssignment;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * MyBatis Mapper：全局搜索的跨表查询。
 *
 * <p>SQL 在 {@code resources/mapper/GlobalSearchMapper.xml} 中维护，按 {@code fullText} 参数
 * 在「MySQL 全文索引 MATCH」与「LIKE 模糊匹配」两套条件间切换，并统一带上数据级权限条件。</p>
 */
@Mapper
public interface GlobalSearchMapper {

    /**
     * 分页检索当前用户可见的活动。
     *
     * @param keyword  关键词
     * @param userId   当前用户 ID
     * @param manage   是否拥有活动全局管理权限
     * @param fullText 是否使用全文索引（索引未就绪或关键词过短时为 false）
     * @param offset   偏移量
     * @param size     条数
     */
    List<Activity> searchActivities(@Param("kw") String keyword,
                                    @Param("userId") Long userId,
                                    @Param("manage") boolean manage,
                                    @Param("fullText") boolean fullText,
                                    @Param("offset") long offset,
                                    @Param("size") int size);

    long countActivities(@Param("kw") String keyword,
                         @Param("userId") Long userId,
                         @Param("manage") boolean manage,
                         @Param("fullText") boolean fullText);

    List<Questionnaire> searchQuestionnaires(@Param("kw") String keyword,
                                             @Param("userId") Long userId,
                                             @Param("fullText") boolean fullText,
                                             @Param("offset") long offset,
                                             @Param("size") int size);

    long countQuestionnaires(@Param("kw") String keyword,
                             @Param("userId") Long userId,
                             @Param("fullText") boolean fullText);

    List<TaskAssignment> searchTasks(@Param("kw") String keyword,
                                     @Param("userId") Long userId,
                                     @Param("fullText") boolean fullText,
                                     @Param("offset") long offset,
                                     @Param("size") int size);

    long countTasks(@Param("kw") String keyword,
                    @Param("userId") Long userId,
                    @Param("fullText") boolean fullText);

    List<Reminder> searchReminders(@Param("kw") String keyword,
                                   @Param("userId") Long userId,
                                   @Param("fullText") boolean fullText,
                                   @Param("offset") long offset,
                                   @Param("size") int size);

    long countReminders(@Param("kw") String keyword,
                        @Param("userId") Long userId,
                        @Param("fullText") boolean fullText);
}
