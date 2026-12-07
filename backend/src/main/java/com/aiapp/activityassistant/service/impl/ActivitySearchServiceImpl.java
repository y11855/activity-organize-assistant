package com.aiapp.activityassistant.service.impl;

import co.elastic.clients.elasticsearch._types.query_dsl.Operator;
import co.elastic.clients.json.JsonData;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.enums.ActivityTag;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ActivityDoc;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.service.ActivitySearchService;
import com.aiapp.activityassistant.vo.ActivitySearchVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 业务实现：活动全文搜索。
 *
 * <p>索引只保存「执行中」活动的可检索字段；ES 不可用时回退数据库模糊查询，
 * 保证报名问卷页在本地未启动 ES 时仍能搜索，不影响其他功能。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActivitySearchServiceImpl implements ActivitySearchService, ApplicationRunner {

    /** 与 ActivityDoc 上的 @Document(indexName) 保持一致 */
    private static final String INDEX_NAME = "activity_search";
    /** 可报名活动的状态：2=执行中 */
    private static final int STATUS_RUNNING = 2;
    /** ES 日期字段格式，与 ActivityDoc 的 DateFormat 一致 */
    private static final DateTimeFormatter ES_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    private final ElasticsearchOperations elasticsearchOperations;
    private final ActivityMapper activityMapper;
    private final QuestionnaireMapper questionnaireMapper;

    /** 启动时全量重建索引，保证历史活动也能被搜到 */
    @Override
    public void run(ApplicationArguments args) {
        rebuild();
    }

    /**
     * 按关键词搜索可报名活动，ES 优先，异常时回退数据库模糊查询。
     *
     * <p>关键词为空直接返回空页，避免构造无意义的全量查询。</p>
     */
    @Override
    public PageVO<ActivitySearchVO> search(String keyword, PageQuery pageQuery) {
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.isEmpty()) {
            return PageVO.of(new ArrayList<>(), 0L, pageQuery.getPage(), pageQuery.getSize());
        }
        try {
            return searchFromEs(kw, pageQuery);
        } catch (Exception e) {
            log.warn("[搜索] Elasticsearch 不可用，回退数据库模糊查询: {}", e.getMessage());
            return searchFromDb(kw, pageQuery);
        }
    }

    /**
     * 写入或删除活动索引。
     *
     * <p>只有执行中的活动进入索引；其余状态直接从索引移除，保证搜索结果都是可报名的活动。
     * 索引异常只告警，不向上抛出，避免拖垮活动主流程。</p>
     */
    @Override
    public void index(Activity activity) {
        if (activity == null || activity.getId() == null) {
            return;
        }
        try {
            if (Integer.valueOf(STATUS_RUNNING).equals(activity.getStatus())) {
                elasticsearchOperations.save(toDoc(activity));
            } else {
                // 非执行中活动不进索引（草稿、已取消均不可报名）
                elasticsearchOperations.delete(String.valueOf(activity.getId()), ActivityDoc.class);
            }
        } catch (Exception e) {
            log.warn("[搜索] 活动索引更新失败, activityId={}: {}", activity.getId(), e.getMessage());
        }
    }

    /**
     * 删除活动索引，异常同样只告警。
     */
    @Override
    public void delete(Long activityId) {
        try {
            elasticsearchOperations.delete(String.valueOf(activityId), ActivityDoc.class);
        } catch (Exception e) {
            log.warn("[搜索] 活动索引删除失败, activityId={}: {}", activityId, e.getMessage());
        }
    }

    /**
     * 全量重建索引：删除旧索引后按实体注解重建映射，再灌入全部执行中的活动。
     *
     * <p>删除索引可彻底清掉已删除活动的残留文档；ES 不可用时返回 0 并降级为数据库搜索。</p>
     *
     * @return 重建的文档数
     */
    @Override
    public int rebuild() {
        try {
            // 全量重建：删除旧索引后按 ActivityDoc 注解重新建索引与映射
            IndexOperations indexOps = elasticsearchOperations.indexOps(ActivityDoc.class);
            if (indexOps.exists()) {
                indexOps.delete();
            }
            indexOps.createWithMapping();
            List<Activity> activities = activityMapper.selectList(new LambdaQueryWrapper<Activity>()
                    .eq(Activity::getStatus, STATUS_RUNNING));
            List<ActivityDoc> docs = activities.stream().map(this::toDoc).toList();
            if (!docs.isEmpty()) {
                elasticsearchOperations.save(docs);
            }
            log.info("[搜索] 活动索引重建完成, index={}, 文档数={}", INDEX_NAME, docs.size());
            return docs.size();
        } catch (Exception e) {
            log.warn("[搜索] Elasticsearch 不可用，跳过索引重建，搜索将回退数据库: {}", e.getMessage());
            return 0;
        }
    }

    /**
     * Elasticsearch 检索：短语命中优先，其次按 IK 分词后的多字段匹配（标题 3 倍、标签 2 倍），
     * 并用 fuzziness 兜底少量错别字。
     */
    private PageVO<ActivitySearchVO> searchFromEs(String keyword, PageQuery pageQuery) {
        String now = LocalDateTime.now().format(ES_DATE);
        NativeQuery query = NativeQuery.builder()
                .withQuery(q -> q.bool(b -> {
                    // 短语完全命中标题/介绍时给额外权重，保证「荧光夜跑」排在零散命中之前
                    b.should(s -> s.matchPhrase(mp -> mp.field("title").query(keyword).boost(8f)));
                    b.should(s -> s.matchPhrase(mp -> mp.field("introduction").query(keyword).boost(2f)));
                    // 分词后的常规匹配：要求所有词都命中
                    b.should(s -> s.multiMatch(mm -> mm
                            .query(keyword)
                            // titlePinyin 参与匹配：中文同音字输入（读数/读书）也能命中
                            .fields("title^3", "titlePinyin^1.5", "tagName^2", "introduction", "description", "location")
                            .operator(Operator.And)));
                    // 错别字兜底：仅在关键词 ≥3 字时开启，且只匹配标题/标签。
                    // 1-2 字词开模糊会把「学术」放大成各种单字近似的无关结果
                    if (keyword.length() >= 3) {
                        b.should(s -> s.multiMatch(mm -> mm
                                .query(keyword)
                                .fields("title^2", "tagName")
                                .operator(Operator.And)
                                .fuzziness("1")));
                    }
                    b.minimumShouldMatch("1");
                    b.filter(f -> f.term(t -> t.field("status").value(STATUS_RUNNING)));
                    // 未设置结束时间的活动视为长期有效
                    b.filter(f -> f.bool(fb -> fb
                            .should(s -> s.range(r -> r.field("endTime").gte(JsonData.of(now))))
                            .should(s -> s.bool(sb -> sb.mustNot(
                                    mn -> mn.exists(e -> e.field("endTime")))))
                            .minimumShouldMatch("1")));
                    return b;
                }))
                .withPageable(PageRequest.of((int) (pageQuery.getPage() - 1), pageQuery.getSize().intValue()))
                .build();
        SearchHits<ActivityDoc> hits = elasticsearchOperations.search(query, ActivityDoc.class);
        List<ActivityDoc> docs = hits.getSearchHits().stream().map(SearchHit::getContent).toList();
        return PageVO.of(enrich(docs), hits.getTotalHits(), pageQuery.getPage(), pageQuery.getSize());
    }

    /**
     * 数据库兜底：ES 未启动时按标题/描述/介绍/地点模糊匹配。
     */
    private PageVO<ActivitySearchVO> searchFromDb(String keyword, PageQuery pageQuery) {
        Page<Activity> page = activityMapper.selectPage(
                new Page<>(pageQuery.getPage(), pageQuery.getSize()),
                new LambdaQueryWrapper<Activity>()
                        .eq(Activity::getStatus, STATUS_RUNNING)
                        .and(w -> w.like(Activity::getTitle, keyword)
                                .or().like(Activity::getDescription, keyword)
                                .or().like(Activity::getIntroduction, keyword)
                                .or().like(Activity::getLocation, keyword))
                        .orderByDesc(Activity::getCreateTime));
        List<ActivityDoc> docs = page.getRecords().stream().map(this::toDoc).toList();
        return PageVO.of(enrich(docs), page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 补全活动对应的报名问卷（用于前端「去报名」跳转与封面展示）。
     */
    private List<ActivitySearchVO> enrich(List<ActivityDoc> docs) {
        if (docs.isEmpty()) {
            return new ArrayList<>();
        }
        List<Long> activityIds = docs.stream().map(ActivityDoc::getId).toList();
        Map<Long, Questionnaire> questionnaireMap = questionnaireMapper.selectList(
                        new LambdaQueryWrapper<Questionnaire>()
                                .in(Questionnaire::getActivityId, activityIds)
                                .eq(Questionnaire::getType, 1)
                                .eq(Questionnaire::getStatus, 1)).stream()
                .collect(Collectors.toMap(Questionnaire::getActivityId, q -> q, (a, b) -> a));

        List<ActivitySearchVO> result = new ArrayList<>(docs.size());
        for (ActivityDoc doc : docs) {
            ActivitySearchVO vo = new ActivitySearchVO();
            BeanUtils.copyProperties(doc, vo);
            Questionnaire q = questionnaireMap.get(doc.getId());
            if (q != null) {
                vo.setQuestionnaireId(q.getId());
                vo.setCoverImage(q.getCoverImage());
            }
            result.add(vo);
        }
        return result;
    }

    /**
     * 活动实体转索引文档，补上标签中文名与拼音字段以支持分词与同音检索。
     */
    private ActivityDoc toDoc(Activity activity) {
        ActivityDoc doc = new ActivityDoc();
        BeanUtils.copyProperties(activity, doc);
        // 标题拼音供同音字容错检索（读数 -> 读书）
        doc.setTitlePinyin(activity.getTitle());
        doc.setTagName(ActivityTag.labelOf(activity.getTag()));
        return doc;
    }
}
