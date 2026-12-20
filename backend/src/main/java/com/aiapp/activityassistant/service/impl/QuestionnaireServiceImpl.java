package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.enums.ActivityTag;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.mq.UserBehaviorPublisher;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.BehaviorReportDTO;
import com.aiapp.activityassistant.dto.QuestionnaireSaveDTO;
import com.aiapp.activityassistant.dto.ResponseExportDTO;
import com.aiapp.activityassistant.dto.ResponseSubmitDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.QuestionnaireLike;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.entity.UserRecommendation;
import com.aiapp.activityassistant.mapper.QuestionnaireLikeMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.mapper.UserRecommendationMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.QuestionnaireService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.OptionCountVO;
import com.aiapp.activityassistant.vo.QuestionStatVO;
import com.aiapp.activityassistant.vo.QuestionnaireResponseVO;
import com.aiapp.activityassistant.vo.QuestionnaireVO;
import com.aiapp.activityassistant.vo.ResponseStatisticsVO;
import com.alibaba.excel.write.style.column.LongestMatchColumnWidthStyleStrategy;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.BeanUtils;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 业务实现：报名问卷领域的具体逻辑（生成、发布、答卷提交、统计与 Excel 导出）。
 *
 * 问卷分报名问卷（type=1）与活动反馈问卷（type=2）：前者随活动发布生成、活动结束自动截止，
 * 后者在活动结束后由用户填写。点赞与浏览行为会上报 Kafka，由 Flink 聚合兴趣标签供推荐使用。
 */
@Service
@RequiredArgsConstructor
public class QuestionnaireServiceImpl extends ServiceImpl<QuestionnaireMapper, Questionnaire>
        implements QuestionnaireService {

    private final ActivityService activityService;
    private final QuestionnaireResponseMapper responseMapper;
    private final QuestionnaireLikeMapper likeMapper;
    private final UserRecommendationMapper recommendationMapper;
    private final UserService userService;
    private final ActivityEventPublisher eventPublisher;
    private final UserBehaviorPublisher behaviorPublisher;
    private final ObjectMapper objectMapper;

    /**
     * 为活动生成默认报名问卷，已存在时直接复用，保证一个活动只有一份报名问卷。
     */
    @Override
    public Long generate(Long activityId) {
        activityService.checkManage(activityId, "questionnaire:manage");
        // 若已存在则直接返回
        Questionnaire existing = getOne(new LambdaQueryWrapper<Questionnaire>()
                .eq(Questionnaire::getActivityId, activityId));
        if (existing != null) {
            return existing.getId();
        }
        Questionnaire q = new Questionnaire();
        q.setActivityId(activityId);
        q.setTitle("活动报名问卷");
        q.setDescription("请填写报名信息");
        q.setQuestions(
                "[{\"title\":\"是否参加\",\"type\":\"single\",\"required\":true,\"options\":[\"参加\",\"不参加\"]},{\"title\":\"备注\",\"type\":\"text\",\"required\":false}]");
        q.setStatus(1);
        save(q);
        return q.getId();
    }

    /**
     * 发布问卷，状态置为已发布（1）。
     */
    @Override
    public void publish(Long id) {
        Questionnaire q = getById(id);
        if (q != null) {
            activityService.checkManage(q.getActivityId(), "questionnaire:manage");
            q.setStatus(1);
            updateById(q);
        }
    }

    /**
     * 截止问卷，状态置为已截止（2），之后不再接受新的答卷。
     */
    @Override
    public void close(Long id) {
        Questionnaire q = getById(id);
        if (q != null) {
            activityService.checkManage(q.getActivityId(), "questionnaire:manage");
            q.setStatus(2);
            updateById(q);
        }
    }

    /**
     * 查询活动下的全部问卷，参与成员即可查看。
     */
    @Override
    public List<QuestionnaireVO> listByActivity(Long activityId) {
        activityService.checkAccess(activityId);
        List<Questionnaire> list = list(new LambdaQueryWrapper<Questionnaire>()
                .eq(Questionnaire::getActivityId, activityId));
        return list.stream().map(q -> {
            QuestionnaireVO vo = new QuestionnaireVO();
            BeanUtils.copyProperties(q, vo);
            return vo;
        }).collect(Collectors.toList());
    }

    /**
     * 编辑问卷基础信息与题目，未传题目时保留原有题目。
     *
     * @throws BusinessException 问卷不存在或无问卷管理权限时抛出
     */
    @Override
    public void update(Long id, QuestionnaireSaveDTO dto) {
        Questionnaire q = getById(id);
        if (q == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 仅活动创建人可编辑问卷
        activityService.checkManage(q.getActivityId(), "questionnaire:manage");
        q.setTitle(dto.getTitle());
        q.setDescription(dto.getDescription());
        q.setCoverImage(dto.getCoverImage());
        if (dto.getQuestions() != null) {
            q.setQuestions(dto.getQuestions());
        }
        updateById(q);
    }

    /**
     * 分页查询我创建的活动下的问卷，并补报名人数。
     *
     * 报名问卷（type=1）与活动反馈问卷（type=2）分开展示，由 type 参数筛选，
     * 不传时只返回报名问卷。
     */
    @Override
    public PageVO<QuestionnaireVO> listMine(PageQuery query, Integer type) {
        Long currentUserId = UserContext.getCurrentUserId();
        List<Activity> myActivities = activityService.list(new LambdaQueryWrapper<Activity>()
                .eq(Activity::getCreatorId, currentUserId));
        if (myActivities.isEmpty()) {
            return PageVO.of(new ArrayList<>(), 0L, query.getPage(), query.getSize());
        }
        List<Long> activityIds = myActivities.stream().map(Activity::getId).toList();
        // 按问卷类型筛选：默认报名问卷，传 2 时展示活动反馈问卷
        int queryType = type == null ? 1 : type;
        Page<Questionnaire> page = page(new Page<>(query.getPage(), query.getSize()),
                new LambdaQueryWrapper<Questionnaire>()
                        .in(Questionnaire::getActivityId, activityIds)
                        .eq(Questionnaire::getType, queryType)
                        .orderByDesc(Questionnaire::getCreateTime));
        List<QuestionnaireVO> records = toVOs(page.getRecords());
        fillResponseCount(records);
        return PageVO.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 分页查询全部已发布的报名问卷，供所有登录用户浏览与填写。
     */
    @Override
    public PageVO<QuestionnaireVO> listPublished(PageQuery query) {
        // 已经报名过的问卷从「全部已发布」中剔除：同一人不能重复填写，
        // 继续展示只会让用户点进去被后端拒绝。取消报名（status=2）的问卷仍会重新出现，允许再次报名。
        Set<Long> registeredIds = responseMapper.selectList(
                        new LambdaQueryWrapper<QuestionnaireResponse>()
                                .select(QuestionnaireResponse::getQuestionnaireId)
                                .eq(QuestionnaireResponse::getRespondentId, UserContext.getCurrentUserId())
                                .eq(QuestionnaireResponse::getStatus, 1))
                .stream()
                .map(QuestionnaireResponse::getQuestionnaireId)
                .collect(Collectors.toSet());
        Page<Questionnaire> page = page(new Page<>(query.getPage(), query.getSize()),
                new LambdaQueryWrapper<Questionnaire>()
                        .eq(Questionnaire::getStatus, 1)
                        .eq(Questionnaire::getType, 1)
                        .notIn(!registeredIds.isEmpty(), Questionnaire::getId, registeredIds)
                        .orderByDesc(Questionnaire::getCreateTime));
        List<QuestionnaireVO> records = toVOs(page.getRecords());
        fillResponseCount(records);
        return PageVO.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 获取问卷详情，附带所属活动的展示信息、点赞与报名状态，供填写页使用。
     *
     * @throws BusinessException 问卷不存在时抛出
     */
    @Override
    public QuestionnaireVO detail(Long id) {
        Questionnaire q = getById(id);
        if (q == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        QuestionnaireVO vo = new QuestionnaireVO();
        BeanUtils.copyProperties(q, vo);
        Activity activity = activityService.getById(q.getActivityId());
        if (activity != null) {
            vo.setActivityTitle(activity.getTitle());
            vo.setActivityTag(activity.getTag());
            vo.setActivityTagName(ActivityTag.labelOf(activity.getTag()));
            // 报名页需要向参与者展示活动详情：介绍、时间、地点
            vo.setIntroduction(activity.getIntroduction());
            vo.setStartTime(activity.getStartTime());
            vo.setEndTime(activity.getEndTime());
            vo.setLocation(activity.getLocation());
        }
        fillLikeInfo(List.of(vo));
        fillRegisteredInfo(List.of(vo));
        return vo;
    }

    /**
     * 提交答卷：同一用户对同一问卷只保留一条记录，重复提交按更新处理。
     *
     * 报名问卷在活动结束时间到达后即拒绝提交，与定时任务自动截止形成双保险；
     * 提交成功后向活动创建人的大屏推送报名事件。
     *
     * @throws BusinessException 问卷不存在、未发布、已截止或活动已结束时抛出
     */
    /**
     * 查询当前用户在某问卷下已提交的答卷，用于填写页回显与「修改报名信息」。
     *
     * 未报名时返回 null，前端据此区分「提交报名」与「更新报名信息」两种状态。
     */
    @Override
    public QuestionnaireResponseVO getMyResponse(Long questionnaireId) {
        Questionnaire questionnaire = getById(questionnaireId);
        if (questionnaire == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 同一用户可能因历史原因存在多条记录，取最新一条，避免 selectOne 抛 TooManyResults
        QuestionnaireResponse existing = responseMapper.selectOne(
                new LambdaQueryWrapper<QuestionnaireResponse>()
                        .eq(QuestionnaireResponse::getQuestionnaireId, questionnaireId)
                        .eq(QuestionnaireResponse::getRespondentId, UserContext.getCurrentUserId())
                        .orderByDesc(QuestionnaireResponse::getSubmitTime)
                        .last("limit 1"));
        if (existing == null) {
            return null;
        }
        QuestionnaireResponseVO vo = new QuestionnaireResponseVO();
        BeanUtils.copyProperties(existing, vo);
        return vo;
    }

    @Override
    public void submitResponse(Long id, ResponseSubmitDTO dto) {
        Questionnaire q = getById(id);
        if (q == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        if (!Objects.equals(q.getStatus(), 1)) {
            throw new BusinessException(ResultCode.STATE_CONFLICT, "问卷未发布或已截止，无法提交");
        }
        Long currentUserId = UserContext.getCurrentUserId();
        // 创建人不能填写自己活动的问卷：否则会出现自己给自己报名、自己审自己的答卷
        Activity activity = activityService.getById(q.getActivityId());
        if (activity != null && Objects.equals(activity.getCreatorId(), currentUserId)) {
            throw new BusinessException(ResultCode.FORBIDDEN, "活动创建人不能填写自己活动的问卷");
        }
        // 报名问卷（type=1）：活动结束时间到后禁止报名，与定时任务自动关闭问卷形成双保险
        if (Objects.equals(q.getType(), 1) && activity != null && activity.getEndTime() != null
                && !LocalDateTime.now().isBefore(activity.getEndTime())) {
            throw new BusinessException(ResultCode.STATE_CONFLICT, "活动已截止，无法报名");
        }
        User user = userService.getById(currentUserId);

        // 同一用户对同一问卷只保留一条答卷：已提交过则更新原记录，避免重复提交把报名人数刷高。
        // 历史数据可能已存在重复行，用 limit 1 取最新一条，避免 selectOne 抛 TooManyResults。
        QuestionnaireResponse existing = responseMapper.selectOne(
                new LambdaQueryWrapper<QuestionnaireResponse>()
                        .eq(QuestionnaireResponse::getQuestionnaireId, q.getId())
                        .eq(QuestionnaireResponse::getRespondentId, currentUserId)
                        .orderByDesc(QuestionnaireResponse::getSubmitTime)
                        .last("limit 1"));
        if (existing != null) {
            // 已经提交过：视为「查看后修改报名信息」，原地更新同一条记录。
            // 不新增行，保证同一人在同一问卷下只有一份报名、统计不会重复计数；
            // 取消过报名的用户重新提交时也会恢复为已报名。
            existing.setAnswer(dto.getAnswer());
            existing.setSubmitTime(LocalDateTime.now());
            existing.setRespondentName(user == null ? "未知用户" : user.getNickname());
            existing.setStatus(1);
            responseMapper.updateById(existing);
            publishRegistration(q, existing.getRespondentName());
            return;
        }

        QuestionnaireResponse response = new QuestionnaireResponse();
        response.setQuestionnaireId(q.getId());
        response.setActivityId(q.getActivityId());
        response.setRespondentId(currentUserId);
        response.setRespondentName(user == null ? "未知用户" : user.getNickname());
        response.setAnswer(dto.getAnswer());
        response.setStatus(1);
        response.setSubmitTime(LocalDateTime.now());
        responseMapper.insert(response);
        publishRegistration(q, response.getRespondentName());
    }

    /**
     * 报名事件投递给活动创建人的大屏（异步，不影响报名主流程）。
     */
    private void publishRegistration(Questionnaire q, String respondentName) {
        Activity activity = activityService.getById(q.getActivityId());
        if (activity != null) {
            eventPublisher.publish(ActivityEventType.REGISTRATION_SUBMITTED, activity.getCreatorId(),
                    activity.getId(), respondentName + " 报名了「" + activity.getTitle() + "」");
        }
    }

    /**
     * 查询报名人员明细，按提交时间倒序，可按报名状态过滤。
     *
     * @throws BusinessException 问卷不存在或无报名管理权限时抛出
     */
    @Override
    public List<QuestionnaireResponseVO> listResponses(Long questionnaireId, Integer status) {
        Questionnaire q = getById(questionnaireId);
        if (q == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        activityService.checkManage(q.getActivityId(), "questionnaire:manage");
        LambdaQueryWrapper<QuestionnaireResponse> qw = new LambdaQueryWrapper<QuestionnaireResponse>()
                .eq(QuestionnaireResponse::getQuestionnaireId, questionnaireId)
                .orderByDesc(QuestionnaireResponse::getSubmitTime);
        if (status != null) {
            qw.eq(QuestionnaireResponse::getStatus, status);
        }
        return responseMapper.selectList(qw).stream().map(r -> {
            QuestionnaireResponseVO vo = new QuestionnaireResponseVO();
            vo.setId(r.getId());
            vo.setRespondentId(r.getRespondentId());
            vo.setRespondentName(r.getRespondentName());
            vo.setAnswer(r.getAnswer());
            vo.setStatus(r.getStatus());
            vo.setSubmitTime(r.getSubmitTime());
            return vo;
        }).collect(Collectors.toList());
    }

    /**
     * 报名统计看板：总人数、按状态分组与按日期时间线，时间线按日期升序便于前端画图。
     */
    @Override
    public ResponseStatisticsVO statistics(Long questionnaireId) {
        Questionnaire q = getById(questionnaireId);
        if (q == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        activityService.checkManage(q.getActivityId(), "questionnaire:manage");

        List<QuestionnaireResponse> all = responseMapper.selectList(
                new LambdaQueryWrapper<QuestionnaireResponse>()
                        .eq(QuestionnaireResponse::getQuestionnaireId, questionnaireId));
        ResponseStatisticsVO vo = new ResponseStatisticsVO();
        vo.setTotal((long) all.size());

        // 按状态分组
        Map<Integer, Long> byStatus = all.stream()
                .collect(Collectors.groupingBy(r -> r.getStatus() == null ? 1 : r.getStatus(),
                        Collectors.counting()));
        vo.setByStatus(byStatus);

        // 按日期时间线（yyyy-MM-dd -> 人数），按日期升序
        Map<String, Long> dayMap = all.stream()
                .filter(r -> r.getSubmitTime() != null)
                .collect(Collectors.groupingBy(r -> r.getSubmitTime().toLocalDate().toString(),
                        java.util.TreeMap::new, Collectors.counting()));
        List<Map<String, Object>> timeline = new ArrayList<>();
        dayMap.forEach((date, count) -> {
            Map<String, Object> item = new HashMap<>();
            item.put("date", date);
            item.put("count", count);
            timeline.add(item);
        });
        vo.setTimeline(timeline);
        // 题目维度统计：选择题给选项次数（柱状图），填空题给原文（前端分词做词云）
        vo.setQuestions(buildQuestionStats(q, all));
        return vo;
    }

    /**
     * 导出报名人员 Excel：内存生成字节流返回，不落临时文件。
     */
    @Override
    public byte[] exportResponses(Long questionnaireId) {
        Questionnaire q = getById(questionnaireId);
        if (q == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        activityService.checkManage(q.getActivityId(), "questionnaire:manage");
        List<QuestionnaireResponse> all = responseMapper.selectList(
                new LambdaQueryWrapper<QuestionnaireResponse>()
                        .eq(QuestionnaireResponse::getQuestionnaireId, questionnaireId)
                        .orderByAsc(QuestionnaireResponse::getSubmitTime));
        List<ResponseExportDTO> rows = new ArrayList<>();
        Activity activity = activityService.getById(q.getActivityId());
        String activityTitle = activity == null ? "" : activity.getTitle();
        for (int i = 0; i < all.size(); i++) {
            QuestionnaireResponse r = all.get(i);
            ResponseExportDTO dto = new ResponseExportDTO();
            dto.setIndex(i + 1);
            dto.setActivityTitle(activityTitle);
            dto.setQuestionnaireTitle(q.getTitle());
            dto.setRespondentName(r.getRespondentName());
            dto.setStatus(r.getStatus() != null && r.getStatus() == 2 ? "已取消" : "已报名");
            // 导出可读文本而不是原始 JSON，避免 Excel 里出现 [{"question":...}] 这种机器格式
            dto.setAnswer(readableAnswer(r.getAnswer()));
            dto.setSubmitTime(r.getSubmitTime());
            rows.add(dto);
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        com.alibaba.excel.EasyExcel.write(out, ResponseExportDTO.class)
                // 按内容自适应列宽，避免时间列显示成 #######
                .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())
                .sheet("报名人员").doWrite(rows);
        return out.toByteArray();
    }

    /**
     * 按题目聚合答卷，供柱状图与词云使用。
     *
     * 题目定义存于 questionnaire.questions（[{title,type,options}]），
     * 答卷存于 questionnaire_response.answer（[{question,answer}]）。
     * 匹配顺序：先按题目标题找，找不到再按数组下标兜底，这样问卷改过题目顺序也不会整题统计落空。
     * 已取消（status=2）的报名不计入选项与文本统计，只统计仍然有效的报名。
     */
    private List<QuestionStatVO> buildQuestionStats(Questionnaire q, List<QuestionnaireResponse> responses) {
        List<QuestionStatVO> result = new ArrayList<>();
        List<Map<String, Object>> definitions = parseJsonArray(q.getQuestions());
        if (definitions.isEmpty()) {
            return result;
        }

        // 逐题初始化统计骨架：选择题先把定义里的选项铺成 0 次，保证没被选的选项也出现在柱状图上
        List<String> titles = new ArrayList<>();
        List<String> types = new ArrayList<>();
        List<Map<String, Long>> optionCounts = new ArrayList<>();
        List<List<String>> textAnswers = new ArrayList<>();
        List<Integer> answeredCounts = new ArrayList<>();
        for (Map<String, Object> definition : definitions) {
            titles.add(asText(definition.get("title")));
            types.add(asText(definition.get("type")));
            Map<String, Long> counts = new LinkedHashMap<>();
            if (definition.get("options") instanceof List<?> options) {
                for (Object option : options) {
                    counts.put(asText(option), 0L);
                }
            }
            optionCounts.add(counts);
            textAnswers.add(new ArrayList<>());
            answeredCounts.add(0);
        }

        for (QuestionnaireResponse response : responses) {
            // 已取消的报名不参与统计
            if (Objects.equals(response.getStatus(), 2)) {
                continue;
            }
            List<Map<String, Object>> items = parseJsonArray(response.getAnswer());
            for (int i = 0; i < items.size(); i++) {
                Map<String, Object> item = items.get(i);
                int index = resolveQuestionIndex(questionOf(item), titles, i);
                if (index < 0) {
                    continue;
                }
                Object value = answerOf(item);
                if (isBlankValue(value)) {
                    continue;
                }
                answeredCounts.set(index, answeredCounts.get(index) + 1);
                if ("text".equals(types.get(index))) {
                    textAnswers.get(index).add(valueAsText(value));
                } else {
                    countOptions(value, optionCounts.get(index));
                }
            }
        }

        for (int i = 0; i < titles.size(); i++) {
            QuestionStatVO stat = new QuestionStatVO();
            stat.setQuestion(titles.get(i));
            stat.setType(types.get(i));
            stat.setAnsweredCount(answeredCounts.get(i));
            if (!optionCounts.get(i).isEmpty()) {
                stat.setOptions(optionCounts.get(i).entrySet().stream()
                        // 计数用 Integer 而不是 Long：全局 Jackson 把 Long 序列化成字符串（防雪花 ID 精度丢失），
                        // 这里若用 Long，前端拿到的 count 会变成 "1"，柱状图无法直接当数值使用
                        .map(entry -> new OptionCountVO(entry.getKey(), entry.getValue().intValue()))
                        .collect(Collectors.toList()));
            }
            if (!textAnswers.get(i).isEmpty()) {
                stat.setTextAnswers(textAnswers.get(i));
            }
            result.add(stat);
        }
        return result;
    }

    /** 把答卷 JSON 拼成「题目：答案；题目：答案」的可读文本，供 Excel 导出与表格摘要使用 */
    private String readableAnswer(String answerJson) {
        List<Map<String, Object>> items = parseJsonArray(answerJson);
        if (items.isEmpty()) {
            return answerJson == null ? "" : answerJson;
        }
        StringBuilder text = new StringBuilder();
        for (Map<String, Object> item : items) {
            String value = valueAsText(answerOf(item));
            if (value.isEmpty()) {
                continue;
            }
            if (text.length() > 0) {
                text.append('；');
            }
            text.append(questionOf(item)).append('：').append(value);
        }
        return text.toString();
    }

    /**
     * 取答卷条目的题目标题。
     *
     * 早期版本的答卷用 {@code title}/{@code value} 作为键，当前版本用 {@code question}/{@code answer}，
     * 这里优先读新键，为空时回退旧键，保证历史答卷也能参与统计与导出。
     */
    private String questionOf(Map<String, Object> item) {
        String question = asText(item.get("question"));
        return question.isEmpty() ? asText(item.get("title")) : question;
    }

    /** 取答卷条目的答案值，同样兼容新旧两种键名 */
    private Object answerOf(Map<String, Object> item) {
        Object answer = item.get("answer");
        return answer == null ? item.get("value") : answer;
    }

    /** 解析 JSON 数组，格式非法或为空时返回空列表，避免脏数据让整个统计接口 500 */
    private List<Map<String, Object>> parseJsonArray(String json) {
        if (json == null || json.isBlank()) {
            return new ArrayList<>();
        }
        try {
            List<Map<String, Object>> list = objectMapper.readValue(json, new TypeReference<>() {
            });
            return list == null ? new ArrayList<>() : list;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    /** 题目标题匹配与下标兜底：标题能对上就用标题，对不上且下标合法则按下标 */
    private int resolveQuestionIndex(String title, List<String> titles, int fallbackIndex) {
        int byTitle = titles.indexOf(title);
        if (byTitle >= 0) {
            return byTitle;
        }
        return fallbackIndex < titles.size() ? fallbackIndex : -1;
    }

    /** 单选记 1 次，多选逐个累加；只统计问卷定义内的选项，避免历史脏数据在图表里产生无意义标签 */
    private void countOptions(Object value, Map<String, Long> counts) {
        if (value instanceof List<?> list) {
            for (Object item : list) {
                countSingleOption(asText(item), counts);
            }
            return;
        }
        countSingleOption(asText(value), counts);
    }

    /** 累加单个选项；问卷未定义任何选项时照实记录，保证手工构造的题目也能统计 */
    private void countSingleOption(String label, Map<String, Long> counts) {
        if (label.isEmpty()) {
            return;
        }
        if (counts.isEmpty() || counts.containsKey(label)) {
            counts.merge(label, 1L, Long::sum);
        }
    }

    /** 判断答案是否为空：null、空串、空数组都视为未作答 */
    private boolean isBlankValue(Object value) {
        if (value == null) {
            return true;
        }
        if (value instanceof List<?> list) {
            return list.isEmpty();
        }
        return asText(value).isEmpty();
    }

    /** 把答案统一转成文本：多选用顿号连接，null 转空串 */
    private String valueAsText(Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof List<?> list) {
            return list.stream().map(this::asText).filter(s -> !s.isEmpty())
                    .collect(Collectors.joining("、"));
        }
        return asText(value);
    }

    /** 安全转字符串，避免 JSON 里的数字/布尔值抛 ClassCastException */
    private String asText(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    /**
     * 自动关闭已到活动结束时间的报名问卷，由调度器周期调用。
     *
     * @return 本轮关闭的问卷数量
     */
    @Override
    public int closeExpiredQuestionnaires() {
        // 只处理已发布的报名问卷（type=1）；反馈问卷（type=2）活动结束后才填写，不受截止影响
        List<Questionnaire> list = list(new LambdaQueryWrapper<Questionnaire>()
                .eq(Questionnaire::getStatus, 1)
                .eq(Questionnaire::getType, 1));
        if (list.isEmpty()) {
            return 0;
        }
        LocalDateTime now = LocalDateTime.now();
        List<Long> activityIds = list.stream().map(Questionnaire::getActivityId).distinct().toList();
        Map<Long, LocalDateTime> endTimeMap = activityService.listByIds(activityIds).stream()
                .filter(a -> a.getEndTime() != null)
                .collect(Collectors.toMap(Activity::getId, Activity::getEndTime));
        int count = 0;
        for (Questionnaire q : list) {
            LocalDateTime end = endTimeMap.get(q.getActivityId());
            // 活动结束时间已到 → 自动截止报名问卷
            if (end != null && !now.isBefore(end)) {
                q.setStatus(2);
                updateById(q);
                count++;
            }
        }
        return count;
    }

    /**
     * 确保活动反馈问卷存在并处于已发布状态，不存在则按默认模板创建。
     */
    @Override
    public Long ensureFeedbackQuestionnaire(Long activityId) {
        Questionnaire existing = getOne(new LambdaQueryWrapper<Questionnaire>()
                .eq(Questionnaire::getActivityId, activityId)
                .eq(Questionnaire::getType, 2));
        if (existing != null) {
            if (!Objects.equals(existing.getStatus(), 1)) {
                existing.setStatus(1);
                updateById(existing);
            }
            return existing.getId();
        }
        Questionnaire q = new Questionnaire();
        q.setActivityId(activityId);
        q.setType(2);
        q.setTitle("活动反馈问卷");
        q.setDescription("感谢您参与本次活动，花 1 分钟填写反馈，帮助我们改进！");
        q.setQuestions(
                "[{\"title\":\"整体满意度\",\"type\":\"single\",\"required\":true,\"options\":[\"非常满意\",\"满意\",\"一般\",\"不满意\"]},"
                        + "{\"title\":\"最满意的环节\",\"type\":\"text\",\"required\":false},"
                        + "{\"title\":\"需要改进的地方\",\"type\":\"text\",\"required\":false},"
                        + "{\"title\":\"其他建议\",\"type\":\"text\",\"required\":false}]");
        q.setStatus(1);
        save(q);
        return q.getId();
    }

    /**
     * 点赞问卷：重复点赞视为幂等成功，成功入库后向 Kafka 上报点赞行为。
     *
     * @throws BusinessException 问卷不存在时抛出
     */
    @Override
    public void like(Long id) {
        Questionnaire q = getById(id);
        if (q == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        Long userId = UserContext.getCurrentUserId();
        boolean exists = likeMapper.selectCount(new LambdaQueryWrapper<QuestionnaireLike>()
                .eq(QuestionnaireLike::getQuestionnaireId, id)
                .eq(QuestionnaireLike::getUserId, userId)) > 0;
        if (exists) {
            return;
        }
        QuestionnaireLike like = new QuestionnaireLike();
        like.setQuestionnaireId(id);
        like.setActivityId(q.getActivityId());
        like.setUserId(userId);
        like.setCreateTime(LocalDateTime.now());
        try {
            likeMapper.insert(like);
        } catch (DuplicateKeyException e) {
            // 并发重复点赞：唯一键兜底，直接视为已点赞
            return;
        }
        // 点赞行为入 Kafka，Flink 据此提升该用户对活动标签的兴趣得分
        Activity activity = activityService.getById(q.getActivityId());
        behaviorPublisher.publish(userId, id, q.getActivityId(),
                activity == null ? null : activity.getTag(), UserBehaviorPublisher.TYPE_LIKE, 0);
    }

    /**
     * 取消点赞：直接物理删除点赞记录，未点赞时也不报错。
     */
    @Override
    public void unlike(Long id) {
        likeMapper.delete(new LambdaQueryWrapper<QuestionnaireLike>()
                .eq(QuestionnaireLike::getQuestionnaireId, id)
                .eq(QuestionnaireLike::getUserId, UserContext.getCurrentUserId()));
    }

    /**
     * 分页查询当前用户点赞过的问卷，按点赞时间倒序。
     */
    @Override
    public PageVO<QuestionnaireVO> listLiked(PageQuery query) {
        List<QuestionnaireLike> likes = likeMapper.selectList(new LambdaQueryWrapper<QuestionnaireLike>()
                .eq(QuestionnaireLike::getUserId, UserContext.getCurrentUserId())
                .orderByDesc(QuestionnaireLike::getCreateTime));
        return sliceByIds(likes.stream().map(QuestionnaireLike::getQuestionnaireId).distinct().toList(), query);
    }

    /**
     * 分页查询当前用户已填写过的问卷，按提交时间倒序，已取消报名的记录不计入。
     *
     * 报名问卷（type=1）与活动反馈问卷（type=2）分开展示，由 type 参数筛选，
     * 不传时只返回报名问卷，与原有行为保持一致。
     */
    @Override
    public PageVO<QuestionnaireVO> listRegistered(PageQuery query, Integer type) {
        Long userId = UserContext.getCurrentUserId();
        List<QuestionnaireResponse> responses = responseMapper.selectList(
                new LambdaQueryWrapper<QuestionnaireResponse>()
                        .eq(QuestionnaireResponse::getRespondentId, userId)
                        .ne(QuestionnaireResponse::getStatus, 2)
                        .orderByDesc(QuestionnaireResponse::getSubmitTime));
        List<Long> questionnaireIds = responses.stream()
                .map(QuestionnaireResponse::getQuestionnaireId).distinct().toList();
        if (questionnaireIds.isEmpty()) {
            return PageVO.of(new ArrayList<>(), 0L, query.getPage(), query.getSize());
        }
        // 仅保留指定类型的问卷：默认报名问卷，传 2 时展示已填写的反馈问卷
        int queryType = type == null ? 1 : type;
        Map<Long, Questionnaire> map = listByIds(questionnaireIds).stream()
                .filter(q -> Objects.equals(q.getType(), queryType))
                .collect(Collectors.toMap(Questionnaire::getId, q -> q));
        List<Questionnaire> ordered = questionnaireIds.stream()
                .map(map::get).filter(Objects::nonNull).toList();
        return slice(ordered, query);
    }

    /**
     * 按兴趣标签推荐活动问卷：取兴趣得分最高的 3 个标签，匹配他人创建且仍在进行的活动。
     *
     * 冷启动（无兴趣标签）直接返回空，而不是退化为「最新发布」，
     * 否则推荐结果会与全部已发布列表完全重合、失去推荐意义；已报名的问卷也会被排除。
     */
    @Override
    public PageVO<QuestionnaireVO> listRecommended(PageQuery query) {
        Long userId = UserContext.getCurrentUserId();
        List<UserRecommendation> interests = recommendationMapper.selectList(
                new LambdaQueryWrapper<UserRecommendation>()
                        .eq(UserRecommendation::getUserId, userId)
                        .orderByDesc(UserRecommendation::getScore)
                        .last("limit 3"));
        Set<Long> registeredIds = registeredQuestionnaireIds(userId);
        if (interests.isEmpty()) {
            // 冷启动不做“最新发布”全量兜底：否则推荐结果会与「全部已发布」完全重合，失去推荐意义
            return PageVO.of(new ArrayList<>(), 0L, query.getPage(), query.getSize());
        }
        List<String> tags = interests.stream().map(UserRecommendation::getTag).toList();
        // 只推荐别人创建的、仍在执行中且未到结束时间的活动，避免推荐自己的活动或已结束活动
        LocalDateTime now = LocalDateTime.now();
        List<Activity> matchedActivities = activityService.list(
                new LambdaQueryWrapper<Activity>()
                        .in(Activity::getTag, tags)
                        .ne(Activity::getCreatorId, userId)
                        .eq(Activity::getStatus, 2)
                        .and(w -> w.isNull(Activity::getEndTime).or().gt(Activity::getEndTime, now)));
        if (matchedActivities.isEmpty()) {
            return PageVO.of(new ArrayList<>(), 0L, query.getPage(), query.getSize());
        }
        // 兴趣标签排名：得分越高越靠前；同标签内保持按发布时间倒序
        Map<String, Integer> tagRank = new HashMap<>();
        for (int i = 0; i < tags.size(); i++) {
            tagRank.put(tags.get(i), i);
        }
        Map<Long, Integer> activityRank = matchedActivities.stream()
                .collect(Collectors.toMap(Activity::getId,
                        a -> tagRank.getOrDefault(a.getTag(), Integer.MAX_VALUE)));
        List<Questionnaire> candidates = list(new LambdaQueryWrapper<Questionnaire>()
                .eq(Questionnaire::getStatus, 1)
                .eq(Questionnaire::getType, 1)
                .in(Questionnaire::getActivityId, activityRank.keySet())
                .orderByDesc(Questionnaire::getCreateTime))
                .stream()
                .filter(q -> !registeredIds.contains(q.getId()))
                .sorted((a, b) -> Integer.compare(
                        activityRank.getOrDefault(a.getActivityId(), Integer.MAX_VALUE),
                        activityRank.getOrDefault(b.getActivityId(), Integer.MAX_VALUE)))
                .toList();
        return slice(candidates, query);
    }

    /**
     * 上报浏览/点赞行为到 Kafka，供 Flink 计算兴趣标签。
     *
     * 属于旁路数据采集：类型不合法或问卷不存在时静默丢弃，不回传错误。
     */
    @Override
    public void reportBehavior(BehaviorReportDTO dto) {
        String type = dto.getType();
        if (!UserBehaviorPublisher.TYPE_VIEW.equals(type) && !UserBehaviorPublisher.TYPE_LIKE.equals(type)) {
            return;
        }
        Questionnaire q = getById(dto.getQuestionnaireId());
        if (q == null) {
            // 行为采集属于旁路数据，问卷不存在时静默丢弃，不影响前端
            return;
        }
        Activity activity = activityService.getById(q.getActivityId());
        behaviorPublisher.publish(UserContext.getCurrentUserId(), q.getId(), q.getActivityId(),
                activity == null ? null : activity.getTag(), type, dto.getDurationSeconds());
    }

    /**
     * 问卷实体转 VO：批量补全活动标题/标签、点赞数、当前用户点赞与报名状态。
     */
    private List<QuestionnaireVO> toVOs(List<Questionnaire> questionnaires) {
        List<QuestionnaireVO> vos = new ArrayList<>();
        if (questionnaires == null || questionnaires.isEmpty()) {
            return vos;
        }
        Map<Long, Activity> activityMap = activityService.listByIds(
                        questionnaires.stream().map(Questionnaire::getActivityId).distinct().toList())
                .stream().collect(Collectors.toMap(Activity::getId, a -> a));
        for (Questionnaire q : questionnaires) {
            QuestionnaireVO vo = new QuestionnaireVO();
            BeanUtils.copyProperties(q, vo);
            Activity activity = activityMap.get(q.getActivityId());
            if (activity != null) {
                vo.setActivityTitle(activity.getTitle());
                vo.setActivityTag(activity.getTag());
                vo.setActivityTagName(ActivityTag.labelOf(activity.getTag()));
            }
            vos.add(vo);
        }
        fillLikeInfo(vos);
        fillRegisteredInfo(vos);
        return vos;
    }

    /**
     * 批量填充点赞数与当前用户点赞状态，两次查询覆盖整页数据，避免逐条统计。
     */
    private void fillLikeInfo(List<QuestionnaireVO> vos) {
        if (vos.isEmpty()) {
            return;
        }
        List<Long> ids = vos.stream().map(QuestionnaireVO::getId).toList();
        Map<Long, Long> countMap = likeMapper.selectList(new LambdaQueryWrapper<QuestionnaireLike>()
                        .select(QuestionnaireLike::getQuestionnaireId)
                        .in(QuestionnaireLike::getQuestionnaireId, ids))
                .stream()
                .collect(Collectors.groupingBy(QuestionnaireLike::getQuestionnaireId, Collectors.counting()));
        Set<Long> likedIds = likeMapper.selectList(new LambdaQueryWrapper<QuestionnaireLike>()
                        .select(QuestionnaireLike::getQuestionnaireId)
                        .eq(QuestionnaireLike::getUserId, UserContext.getCurrentUserId())
                        .in(QuestionnaireLike::getQuestionnaireId, ids))
                .stream().map(QuestionnaireLike::getQuestionnaireId).collect(Collectors.toSet());
        vos.forEach(vo -> {
            vo.setLikeCount(countMap.getOrDefault(vo.getId(), 0L).intValue());
            vo.setLiked(likedIds.contains(vo.getId()));
        });
    }

    /**
     * 批量填充当前用户报名状态。
     */
    private void fillRegisteredInfo(List<QuestionnaireVO> vos) {
        if (vos.isEmpty()) {
            return;
        }
        Set<Long> registeredIds = registeredQuestionnaireIds(UserContext.getCurrentUserId());
        vos.forEach(vo -> vo.setRegistered(registeredIds.contains(vo.getId())));
    }

    /**
     * 当前用户已报名的问卷 ID 集合（已取消报名的记录不计入）。
     */
    private Set<Long> registeredQuestionnaireIds(Long userId) {
        return responseMapper.selectList(new LambdaQueryWrapper<QuestionnaireResponse>()
                        .select(QuestionnaireResponse::getQuestionnaireId)
                        .eq(QuestionnaireResponse::getRespondentId, userId)
                        .ne(QuestionnaireResponse::getStatus, 2))
                .stream().map(QuestionnaireResponse::getQuestionnaireId).collect(Collectors.toSet());
    }

    /**
     * 批量统计报名人数，避免逐条查询。
     */
    private void fillResponseCount(List<QuestionnaireVO> vos) {
        if (vos.isEmpty()) {
            return;
        }
        List<Long> ids = vos.stream().map(QuestionnaireVO::getId).toList();
        Map<Long, Long> countMap = responseMapper.selectList(new LambdaQueryWrapper<QuestionnaireResponse>()
                        .select(QuestionnaireResponse::getQuestionnaireId)
                        .in(QuestionnaireResponse::getQuestionnaireId, ids))
                .stream()
                .collect(Collectors.groupingBy(QuestionnaireResponse::getQuestionnaireId, Collectors.counting()));
        vos.forEach(vo -> vo.setResponseCount(countMap.getOrDefault(vo.getId(), 0L).intValue()));
    }

    /**
     * 按问卷 ID 顺序加载并分页（保持点赞/报名的时间倒序）。
     */
    private PageVO<QuestionnaireVO> sliceByIds(List<Long> questionnaireIds, PageQuery query) {
        if (questionnaireIds.isEmpty()) {
            return PageVO.of(new ArrayList<>(), 0L, query.getPage(), query.getSize());
        }
        Map<Long, Questionnaire> map = listByIds(questionnaireIds).stream()
                .collect(Collectors.toMap(Questionnaire::getId, q -> q));
        List<Questionnaire> ordered = questionnaireIds.stream()
                .map(map::get).filter(Objects::nonNull).toList();
        return slice(ordered, query);
    }

    /**
     * 内存分页：统一补齐活动信息、点赞与报名状态、报名人数。
     */
    private PageVO<QuestionnaireVO> slice(List<Questionnaire> all, PageQuery query) {
        long page = query.getPage();
        long size = query.getSize();
        int from = (int) Math.min((page - 1) * size, all.size());
        int to = (int) Math.min(from + size, all.size());
        List<QuestionnaireVO> vos = toVOs(all.subList(from, to));
        fillResponseCount(vos);
        return PageVO.of(vos, all.size(), page, size);
    }
}
