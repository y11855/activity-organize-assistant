package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.agent.ActivityAgent;
import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.enums.ActivityTag;
import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.mq.ActivityEventPublisher;
import com.aiapp.activityassistant.common.mq.ActivityEventType;
import com.aiapp.activityassistant.common.redis.RedisService;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.IdempotentKeyGenerator;
import com.aiapp.activityassistant.dto.ActivityGenerateDTO;
import com.aiapp.activityassistant.dto.ActivitySaveDTO;
import com.aiapp.activityassistant.dto.ReminderDraftDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.Material;
import com.aiapp.activityassistant.entity.Message;
import com.aiapp.activityassistant.entity.Questionnaire;
import com.aiapp.activityassistant.entity.QuestionnaireResponse;
import com.aiapp.activityassistant.entity.Reminder;
import com.aiapp.activityassistant.entity.TaskAssignment;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.mapper.MaterialMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireMapper;
import com.aiapp.activityassistant.mapper.QuestionnaireResponseMapper;
import com.aiapp.activityassistant.mapper.ReminderMapper;
import com.aiapp.activityassistant.service.ActivitySearchService;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.TaskService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ActivityDraftVO;
import com.aiapp.activityassistant.vo.ActivityVO;
import com.aiapp.activityassistant.vo.MaterialVO;
import com.aiapp.activityassistant.vo.TaskVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 业务实现：活动领域的具体逻辑（权限校验、详情缓存、AI 草稿与发布编排）。
 *
 * 状态机：待策划（0）→ 策划中（1）→ 待确认（5）→ 执行中（2）→ 已完成（3），
 * 任意非生成中状态均可转为已取消（4）。详情读取带 Redis 缓存，所有写操作后必须失效缓存，
 * 发布与取消还会同步维护全文搜索索引。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ActivityServiceImpl extends ServiceImpl<ActivityMapper, Activity>
        implements ActivityService {

    /** 活动详情缓存 key 前缀（RedisService 会再补全局前缀 activity:） */
    private static final String DETAIL_CACHE_KEY = "cache:activity:detail:";
    /** 详情缓存有效期 2 分钟，兜底 Agent 异步编排期间的短暂不一致 */
    private static final Duration DETAIL_CACHE_TTL = Duration.ofMinutes(2);
    /** 空值哨兵：把“这条活动不存在”也缓存下来，防止同一个 id 反复穿透到数据库 */
    private static final String NULL_CACHE_MARKER = "__NULL__";
    /** 空值缓存时长：远短于正常详情，活动后续被创建/恢复后能较快恢复可读 */
    private static final Duration NULL_CACHE_TTL = Duration.ofSeconds(30);
    /** 详情缓存重建锁：热点 key 过期时只放一个请求回源，其余等待（防击穿） */
    private static final String DETAIL_LOCK_KEY = "lock:cache:activity:detail:";
    private static final Duration DETAIL_LOCK_TTL = Duration.ofSeconds(3);
    /** 抢锁失败方最多等待 3 × 50ms = 150ms，等不到再自行兜底查库 */
    private static final int DETAIL_LOCK_RETRY = 3;
    private static final long DETAIL_LOCK_WAIT_MILLIS = 50L;

    private final MaterialMapper materialMapper;
    private final TaskService taskService;
    private final RedisService redisService;
    private final QuestionnaireMapper questionnaireMapper;
    private final QuestionnaireResponseMapper questionnaireResponseMapper;
    private final ReminderMapper reminderMapper;
    private final MessageService messageService;
    private final UserService userService;
    private final IdempotentKeyGenerator idempotentKeyGenerator;
    private final ActivityEventPublisher eventPublisher;
    private final ActivitySearchService activitySearchService;

    /** 草稿 JSON 序列化/反序列化共用 JacksonConfig 中配置的 draftObjectMapper（支持 LocalDateTime） */
    @Qualifier("draftObjectMapper")
    private final ObjectMapper draftMapper;

    /** 活动开始前默认提醒提前量（分钟）；发起人未自定义提醒时，发布后自动创建一条默认提醒 */
    @Value("${activity-assistant.reminder.default-advance-minutes:30}")
    private int defaultReminderAdvanceMinutes;

    /**
     * Agent 又依赖 ActivityService，构成构造器循环，用字段注入 + @Lazy 打破
     */
    @org.springframework.context.annotation.Lazy
    @org.springframework.beans.factory.annotation.Autowired
    private ActivityAgent activityAgent;

    /**
     * 一句话发起活动，落库为待策划草稿。
     *
     * 活动标签为 AI 推荐算法的输入维度，必须命中预设枚举；
     * 勾选的成员会立即收到参与通知，通知失败不影响活动创建。
     */
    @Override
    public Long create(ActivitySaveDTO dto) {
        Long currentUserId = UserContext.getCurrentUserId();
        // 活动属性标签为必选项，且必须是预设枚举之一（推荐算法依赖该维度）
        if (!ActivityTag.isValid(dto.getTag())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择合法的活动属性标签");
        }
        Activity activity = new Activity();
        BeanUtils.copyProperties(dto, activity, "memberIds");
        // memberIds 是 List<Long>，落库为 JSON 字符串
        if (dto.getMemberIds() != null && !dto.getMemberIds().isEmpty()) {
            activity.setMemberIds(cn.hutool.json.JSONUtil.toJsonStr(dto.getMemberIds()));
        }
        activity.setCreatorId(currentUserId);
        activity.setStatus(0);
        activity.setDraftStatus(0);
        save(activity);
        // 活动创建成功后，被勾选的成员立即收到「已参与」站内通知
        notifyMembersJoined(activity, dto.getMemberIds());
        eventPublisher.publish(ActivityEventType.ACTIVITY_CREATED,
                currentUserId, activity.getId(), "创建活动：" + dto.getTitle());
        // AI 生成需发起人勾选生成项后另行触发（POST /activities/{id}/generate）
        return activity.getId();
    }

    /**
     * 触发 AI 生成活动内容草稿，状态置为策划中后异步交给 Agent。
     *
     * 先落库并清缓存再发起异步任务，前端轮询详情即可看到策划中状态。
     *
     * @throws BusinessException 无权限、状态不允许生成或未勾选生成项时抛出
     */
    @Override
    public void generate(Long id, ActivityGenerateDTO options) {
        checkOwnership(id);
        Activity activity = getById(id);
        if (activity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        Integer status = activity.getStatus();
        // 状态互斥：仅「草稿」或「待确认」允许触发 AI 生成
        if (status == null || (status != 0 && status != 5)) {
            throw new BusinessException(ResultCode.STATE_CONFLICT,
                    "当前状态（" + activityStatusLabel(status) + "）不可生成内容");
        }
        if (options == null || !options.anySelected()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请至少勾选一项需要 AI 生成的内容");
        }
        activity.setGenerateOptions(cn.hutool.json.JSONUtil.toJsonStr(options));
        activity.setStatus(1);
        activity.setDraftStatus(0);
        activity.setDraftContent(null);
        updateById(activity);
        evictDetailCache(id);
        // 异步生成草稿，前端轮询详情状态
        activityAgent.generateDraft(id, options);
    }

    /**
     * 读取 AI 生成的内容草稿，供预览与编辑。
     *
     * @throws BusinessException 草稿为空（尚未生成或已发布）时抛出前置条件异常
     */
    @Override
    public ActivityDraftVO draft(Long id) {
        checkOwnership(id);
        Activity activity = getById(id);
        if (activity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        if (activity.getDraftContent() == null || activity.getDraftContent().isBlank()) {
            throw new BusinessException(ResultCode.PRECONDITION_FAILED, "暂无待确认的 AI 生成内容");
        }
        return readDraft(activity.getDraftContent());
    }

    /**
     * 保存发起人对草稿的编辑，同时同步活动介绍字段。
     *
     * @throws BusinessException 非待确认状态时抛出状态冲突
     */
    @Override
    public void updateDraft(Long id, ActivityDraftVO draft) {
        checkOwnership(id);
        Activity activity = getById(id);
        if (activity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 状态互斥：仅「待确认」状态的内容可编辑
        if (!Objects.equals(activity.getStatus(), 5)
                || !Integer.valueOf(1).equals(activity.getDraftStatus())) {
            throw new BusinessException(ResultCode.STATE_CONFLICT, "仅待确认状态的内容可以编辑");
        }
        activity.setDraftContent(writeDraft(draft));
        activity.setPlanContent(draft.getPlanContent());
        updateById(activity);
        evictDetailCache(id);
        log.info("[活动] 草稿已更新, activityId={}", id);
    }

    /**
     * 确认发布：把草稿内容正式落库为物料清单、任务分工、报名问卷与定时提醒。
     *
     * 整体在一个事务内完成，任一步失败全部回滚；成功后状态置为执行中并写入搜索索引。
     *
     * @throws BusinessException 非待确认状态或草稿未就绪时抛出
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id) {
        checkOwnership(id);
        Activity activity = getById(id);
        if (activity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        // 状态互斥：必须处于「待确认」且草稿就绪，防止未经确认直接发布
        if (!Objects.equals(activity.getStatus(), 5)
                || !Integer.valueOf(1).equals(activity.getDraftStatus())) {
            throw new BusinessException(ResultCode.STATE_CONFLICT, "当前状态不可确认发布，请先完成 AI 生成");
        }
        ActivityDraftVO draft = readDraft(activity.getDraftContent());
        ActivityGenerateDTO options = draft.getOptions() == null ? new ActivityGenerateDTO() : draft.getOptions();

        // 1. 物料清单：先清空旧的，再按草稿落库
        materialMapper.delete(new LambdaQueryWrapper<Material>().eq(Material::getActivityId, id));
        if (draft.getMaterials() != null) {
            for (MaterialVO m : draft.getMaterials()) {
                Material entity = new Material();
                BeanUtils.copyProperties(m, entity, "id");
                entity.setActivityId(id);
                materialMapper.insert(entity);
            }
        }

        // 2. 任务分工：先清空旧的，再按草稿落库（此时才正式发布任务）
        taskService.remove(new LambdaQueryWrapper<TaskAssignment>().eq(TaskAssignment::getActivityId, id));
        if (draft.getTasks() != null) {
            for (com.aiapp.activityassistant.dto.TaskAssignDTO task : draft.getTasks()) {
                task.setActivityId(id);
                taskService.assign(task);
            }
        }

        // 3. 报名问卷：按草稿题目发布
        if (options.wantQuestionnaire() && draft.getQuestions() != null && !draft.getQuestions().isEmpty()) {
            String questionsJson = writeJson(draft.getQuestions());
            Questionnaire existing = questionnaireMapper.selectOne(new LambdaQueryWrapper<Questionnaire>()
                    .eq(Questionnaire::getActivityId, id));
            if (existing == null) {
                Questionnaire q = new Questionnaire();
                q.setActivityId(id);
                q.setTitle("活动报名问卷");
                q.setDescription("请填写报名信息");
                q.setCoverImage(draft.getCoverImage());
                q.setQuestions(questionsJson);
                q.setStatus(1);
                questionnaireMapper.insert(q);
            } else {
                // 草稿设置了封面才覆盖，避免清空已上传的封面
                if (draft.getCoverImage() != null) {
                    existing.setCoverImage(draft.getCoverImage());
                }
                existing.setQuestions(questionsJson);
                existing.setStatus(1);
                questionnaireMapper.updateById(existing);
            }
        }

        // 4. 定时提醒：草稿未提供提醒时，自动创建一条默认提醒（活动开始前 N 分钟提醒创建者）
        List<ReminderDraftDTO> reminders = draft.getReminders();
        if (reminders == null || reminders.isEmpty()) {
            reminders = buildDefaultReminders(activity);
        }
        createReminders(id, reminders);

        // 5. 活动介绍落库：AI 生成的介绍写入活动（为空则保留创建时手写的介绍）
        if (draft.getIntroduction() != null && !draft.getIntroduction().isBlank()) {
            activity.setIntroduction(draft.getIntroduction());
        }

        // 6. 状态流转：待确认 → 执行中，草稿标记已确认
        activity.setStatus(2);
        activity.setDraftStatus(2);
        activity.setDraftContent(null);
        updateById(activity);
        evictDetailCache(id);
        eventPublisher.publish(ActivityEventType.ACTIVITY_PUBLISHED,
                activity.getCreatorId(), id, "发布活动：" + activity.getTitle());
        // 发布后的活动才可报名，同步写入全文搜索索引
        activitySearchService.index(activity);
        log.info("[活动] 内容已确认发布, activityId={}", id);
    }

    /**
     * 取消活动：先截止全部问卷、取消未触发的提醒，再按需删除或保留活动记录。
     *
     * 删除模式会级联清理报名、问卷、任务、物料、提醒与站内消息；
     * 保留模式仅把活动置为已取消。两种模式都会移除搜索索引。
     *
     * @throws BusinessException AI 生成中或活动已取消（且未选择删除）时抛出状态冲突
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long id, boolean deleteRecord) {
        checkOwnership(id);
        Activity activity = getById(id);
        if (activity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        Integer status = activity.getStatus();
        // 状态互斥：AI 生成中不允许取消，避免生成回写与取消状态冲突
        if (Integer.valueOf(1).equals(status)) {
            throw new BusinessException(ResultCode.STATE_CONFLICT, "AI 正在生成内容，请等待生成完成后再取消活动");
        }
        if (Integer.valueOf(4).equals(status) && !deleteRecord) {
            throw new BusinessException(ResultCode.STATE_CONFLICT, "活动已取消");
        }

        // 1. 所有关联报名问卷自动截止，禁止新用户继续提交报名
        List<Questionnaire> questionnaires = questionnaireMapper.selectList(
                new LambdaQueryWrapper<Questionnaire>().eq(Questionnaire::getActivityId, id));
        for (Questionnaire q : questionnaires) {
            if (!Integer.valueOf(2).equals(q.getStatus())) {
                q.setStatus(2);
                questionnaireMapper.updateById(q);
            }
        }
        // 2. 待触发的提醒一并取消，避免活动取消后仍发送提醒
        List<Reminder> reminders = reminderMapper.selectList(new LambdaQueryWrapper<Reminder>()
                .eq(Reminder::getActivityId, id)
                .eq(Reminder::getStatus, 0));
        for (Reminder r : reminders) {
            r.setStatus(2);
            reminderMapper.updateById(r);
        }

        if (deleteRecord) {
            // 级联删除活动及其全部关联数据，避免残留脏数据
            questionnaireResponseMapper.delete(new LambdaQueryWrapper<QuestionnaireResponse>()
                    .eq(QuestionnaireResponse::getActivityId, id));
            questionnaireMapper.delete(new LambdaQueryWrapper<Questionnaire>()
                    .eq(Questionnaire::getActivityId, id));
            taskService.remove(new LambdaQueryWrapper<TaskAssignment>()
                    .eq(TaskAssignment::getActivityId, id));
            materialMapper.delete(new LambdaQueryWrapper<Material>().eq(Material::getActivityId, id));
            reminderMapper.delete(new LambdaQueryWrapper<Reminder>().eq(Reminder::getActivityId, id));
            messageService.remove(new LambdaQueryWrapper<Message>().eq(Message::getActivityId, id));
            removeById(id);
            log.info("[活动] 已取消并删除活动记录, activityId={}, 级联截止问卷={}", id, questionnaires.size());
        } else {
            activity.setStatus(4);
            activity.setDraftStatus(0);
            activity.setDraftContent(null);
            updateById(activity);
            log.info("[活动] 已取消（保留记录）, activityId={}, 级联截止问卷={}", id, questionnaires.size());
        }
        evictDetailCache(id);
        // 取消后不可报名，移出全文搜索索引
        activitySearchService.delete(id);
        eventPublisher.publish(ActivityEventType.ACTIVITY_CANCELLED,
                activity.getCreatorId(), id, "取消活动：" + activity.getTitle());
    }

    /**
     * 把提醒草稿批量落库为待触发提醒。
     *
     * 逐条生成幂等键，保证重复发布时不会产生重复提醒。
     */
    @Override
    public void createReminders(Long activityId, List<ReminderDraftDTO> reminders) {
        if (reminders == null || reminders.isEmpty()) {
            return;
        }
        for (ReminderDraftDTO dto : reminders) {
            Reminder reminder = new Reminder();
            BeanUtils.copyProperties(dto, reminder);
            reminder.setActivityId(activityId);
            reminder.setStatus(0);
            reminder.setRetryCount(0);
            reminder.setIdempotentKey(idempotentKeyGenerator.generate(
                    "reminder", String.valueOf(activityId),
                    String.valueOf(dto.getTargetUserId()),
                    String.valueOf(dto.getTriggerTime()),
                    dto.getTitle()));
            reminderMapper.insert(reminder);
        }
    }

    /**
     * 构造默认提醒：活动开始前 defaultReminderAdvanceMinutes 分钟提醒创建者。
     * 未设置开始时间时返回空列表，由创建者后续自定义提醒时间。
     */
    private List<ReminderDraftDTO> buildDefaultReminders(Activity activity) {
        List<ReminderDraftDTO> list = new ArrayList<>();
        LocalDateTime start = activity.getStartTime();
        if (start == null) {
            log.info("[活动] 未设置开始时间，跳过默认提醒创建, activityId={}", activity.getId());
            return list;
        }
        User creator = userService.getById(activity.getCreatorId());
        String creatorName = creator == null ? null
                : (creator.getNickname() == null ? creator.getUsername() : creator.getNickname());
        LocalDateTime trigger = start.minusMinutes(defaultReminderAdvanceMinutes);
        // 开始时间已临近/已过，则退化为 1 分钟后触发，避免提醒一创建就过期
        if (!trigger.isAfter(LocalDateTime.now())) {
            trigger = LocalDateTime.now().plusMinutes(1);
        }
        ReminderDraftDTO r = new ReminderDraftDTO();
        r.setTitle("活动提醒：" + activity.getTitle());
        r.setContent("活动「" + activity.getTitle() + "」将于 " + start
                + (activity.getLocation() == null ? "" : "，地点：" + activity.getLocation()) + " 开始，请做好准备。");
        r.setTargetUserId(activity.getCreatorId());
        r.setTargetUserName(creatorName);
        r.setTriggerTime(trigger);
        list.add(r);
        return list;
    }

    /**
     * 读取草稿 JSON，解析失败时提示重新生成。
     */
    private ActivityDraftVO readDraft(String json) {
        try {
            return draftMapper.readValue(json, ActivityDraftVO.class);
        } catch (Exception e) {
            log.error("[活动] 草稿解析失败", e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "草稿数据解析失败，请重新生成");
        }
    }

    /**
     * 写入草稿 JSON。
     */
    private String writeDraft(ActivityDraftVO draft) {
        return writeJson(draft);
    }

    /**
     * 通用 JSON 序列化，统一走支持时间的 draftObjectMapper。
     */
    private String writeJson(Object value) {
        try {
            return draftMapper.writeValueAsString(value);
        } catch (Exception e) {
            log.error("[活动] 草稿序列化失败", e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "草稿数据保存失败");
        }
    }

    /**
     * 获取活动详情（含物料、任务与成员姓名），带 Redis 缓存。
     *
     * 缓存三大问题在这里集中处理：
     * 穿透——不存在的 id 缓存空值哨兵，只穿透一次；
     * 击穿——重建缓存前抢 SET NX 锁，只放一个请求回源；
     * 雪崩——回填时 TTL 加随机抖动，避免大批 key 同时过期。
     */
    @Override
    public ActivityVO detail(Long id) {
        String cacheKey = DETAIL_CACHE_KEY + id;

        // 0. 先看空值哨兵：不存在的 id 不再查库，也不再进入后续流程
        if (NULL_CACHE_MARKER.equals(readCacheQuietly(cacheKey))) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }

        // 权限校验必须在缓存之前：创建人或参与成员才可访问
        checkAccessCachedNotFound(id, cacheKey);

        // 1. 命中正常缓存直接返回
        ActivityVO cached = readDetailCache(cacheKey);
        if (cached != null) {
            // 旧缓存可能缺少创建人昵称与成员 ID，缺失时按库补齐后再返回
            if (cached.getCreatorName() == null || cached.getMemberIds() == null) {
                Activity activity = getById(id);
                if (activity != null) {
                    cached.setCreatorName(resolveUserName(activity.getCreatorId()));
                    cached.setMemberIds(mergeMemberIds(activity));
                }
            }
            return cached;
        }

        // 2. 未命中：抢到重建锁的请求回源；抢不到的短暂等待缓存重生，等不到再兜底查库
        boolean locked = tryLockDetail(id);
        try {
            if (!locked) {
                ActivityVO rebuilt = waitForRebuild(cacheKey);
                if (rebuilt != null) {
                    return rebuilt;
                }
            }
            return loadAndCacheDetail(id, cacheKey);
        } finally {
            if (locked) {
                redisService.delete(DETAIL_LOCK_KEY + id);
            }
        }
    }

    /**
     * 权限校验，并把“活动不存在”写进缓存。
     *
     * 因为 {@link #checkAccess} 在活动缺失时就抛 NOT_FOUND，空值缓存只能挂在这里，
     * 否则同一个不存在的 id 每次请求都会查一次库。
     */
    private void checkAccessCachedNotFound(Long id, String cacheKey) {
        try {
            checkAccess(id);
        } catch (BusinessException e) {
            if (ResultCode.NOT_FOUND.getCode().equals(e.getCode())) {
                writeCacheQuietly(cacheKey, NULL_CACHE_MARKER, NULL_CACHE_TTL);
            }
            throw e;
        }
    }

    /**
     * 读详情缓存：null 表示未命中需要回源；命中空值哨兵直接按不存在处理。
     */
    private ActivityVO readDetailCache(String cacheKey) {
        Object cached = readCacheQuietly(cacheKey);
        if (cached instanceof ActivityVO vo) {
            return vo;
        }
        if (NULL_CACHE_MARKER.equals(cached)) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        return null;
    }

    /** 读缓存：Redis 不可用时返回 null 退化为查库，不让缓存故障演变成接口 500 */
    private Object readCacheQuietly(String cacheKey) {
        try {
            return redisService.get(cacheKey);
        } catch (Exception e) {
            log.warn("[活动] 详情缓存读取失败，降级为查库 key={}", cacheKey, e);
            return null;
        }
    }

    /** 写缓存：失败只记录告警，不影响业务返回 */
    private void writeCacheQuietly(String cacheKey, Object value, Duration ttl) {
        try {
            redisService.set(cacheKey, value, ttl);
        } catch (Exception e) {
            log.warn("[活动] 详情缓存写入失败 key={}", cacheKey, e);
        }
    }

    /** 抢重建锁：SET NX EX，锁 3 秒自动过期避免死锁；Redis 异常时放弃互斥，保证可用性 */
    private boolean tryLockDetail(Long id) {
        try {
            return redisService.setIfAbsent(DETAIL_LOCK_KEY + id,
                    String.valueOf(System.currentTimeMillis()), DETAIL_LOCK_TTL);
        } catch (Exception e) {
            log.warn("[活动] 详情缓存锁获取失败，跳过互斥 id={}", id, e);
            return true;
        }
    }

    /** 抢锁失败方：短暂等待后重读缓存，最多等 150ms */
    private ActivityVO waitForRebuild(String cacheKey) {
        for (int i = 0; i < DETAIL_LOCK_RETRY; i++) {
            try {
                Thread.sleep(DETAIL_LOCK_WAIT_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            ActivityVO rebuilt = readDetailCache(cacheKey);
            if (rebuilt != null) {
                return rebuilt;
            }
        }
        return null;
    }

    /**
     * 回源查库并回填缓存（物料清单、任务列表在这里统一组装）。
     *
     * 活动不存在时写入空值哨兵，避免不存在的 id 反复打到数据库；
     * 回填时 TTL 走随机抖动，避免大量活动同时过期。
     */
    private ActivityVO loadAndCacheDetail(Long id, String cacheKey) {
        Activity activity = getById(id);
        if (activity == null) {
            writeCacheQuietly(cacheKey, NULL_CACHE_MARKER, NULL_CACHE_TTL);
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        ActivityVO vo = new ActivityVO();
        BeanUtils.copyProperties(activity, vo);
        vo.setTagName(ActivityTag.labelOf(activity.getTag()));
        vo.setCreatorName(resolveUserName(activity.getCreatorId()));
        vo.setMemberIds(mergeMemberIds(activity));
        vo.setMemberNames(resolveMemberNames(activity.getMemberIds()));

        // 物料清单
        List<Material> materials = materialMapper.selectList(
                new LambdaQueryWrapper<Material>().eq(Material::getActivityId, id));
        vo.setMaterials(materials.stream().map(m -> {
            MaterialVO mvo = new MaterialVO();
            BeanUtils.copyProperties(m, mvo);
            return mvo;
        }).collect(Collectors.toList()));

        // 任务列表：状态统一换算，已过截止时间的未完成任务以已逾期展示
        List<TaskAssignment> tasks = taskService.listByActivity(id);
        vo.setTasks(tasks.stream().map(t -> {
            TaskVO tvo = new TaskVO();
            BeanUtils.copyProperties(t, tvo);
            tvo.setStatus(taskService.resolveDisplayStatus(t));
            return tvo;
        }).collect(Collectors.toList()));

        writeCacheQuietly(cacheKey, vo, RedisService.jitter(DETAIL_CACHE_TTL));
        return vo;
    }

    /**
     * 分页查询当前用户创建的活动，按创建时间倒序。
     */
    @Override
    public PageVO<ActivityVO> listMine(PageQuery query) {
        Long currentUserId = UserContext.getCurrentUserId();
        Page<Activity> page = page(new Page<>(query.getPage(), query.getSize()),
                new LambdaQueryWrapper<Activity>()
                        .eq(Activity::getCreatorId, currentUserId)
                        .orderByDesc(Activity::getCreateTime));
        List<ActivityVO> records = page.getRecords().stream().map(a -> {
            ActivityVO vo = new ActivityVO();
            BeanUtils.copyProperties(a, vo);
            vo.setTagName(ActivityTag.labelOf(a.getTag()));
            return vo;
        }).collect(Collectors.toList());
        return PageVO.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 分页查询当前用户作为参与成员的活动（「我的参与」）。
     *
     * 成员关系存为 JSON 数组，无法用 SQL 精确匹配，因此先按创建时间倒序取出，
     * 再在内存中判定归属并手工分页。
     */
    @Override
    public PageVO<ActivityVO> listParticipated(PageQuery query) {
        Long currentUserId = UserContext.getCurrentUserId();
        // member_ids 是 JSON 字符串，先按创建时间倒序取有成员的活动，再精确匹配用户 ID，避免 LIKE 误命中
        List<Activity> matched = list(new LambdaQueryWrapper<Activity>()
                .isNotNull(Activity::getMemberIds)
                .orderByDesc(Activity::getCreateTime)).stream()
                .filter(a -> parseMemberIds(a.getMemberIds()).contains(currentUserId))
                .toList();
        long page = query.getPage();
        long size = query.getSize();
        int from = (int) Math.min((page - 1) * size, matched.size());
        int to = (int) Math.min(from + size, matched.size());
        List<ActivityVO> records = matched.subList(from, to).stream().map(a -> {
            ActivityVO vo = new ActivityVO();
            BeanUtils.copyProperties(a, vo);
            vo.setTagName(ActivityTag.labelOf(a.getTag()));
            vo.setMemberNames(resolveMemberNames(a.getMemberIds()));
            return vo;
        }).toList();
        return PageVO.of(records, matched.size(), page, size);
    }

    /**
     * 校验访问权限：创建人、参与成员或拥有活动管理权限者放行。
     *
     * @throws BusinessException 活动不存在或当前用户无访问权限时抛出
     */
    @Override
    public void checkAccess(Long activityId) {
        Activity activity = getById(activityId);
        if (activity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        Long currentUserId = UserContext.getCurrentUserId();
        // 活动负责人（拥有 activity:manage）可全局管理，需能进入任意活动详情
        if (currentUserId.equals(activity.getCreatorId())
                || parseMemberIds(activity.getMemberIds()).contains(currentUserId)
                || UserContext.hasPermission("activity:manage")) {
            return;
        }
        throw new BusinessException(ResultCode.FORBIDDEN, "你不是该活动的参与成员，无权访问");
    }

    /**
     * 生成活动复盘总结。
     *
     * 同步调用 Agent：权限校验依赖请求线程的登录上下文，异步线程继承不到。
     *
     * @return 复盘文本
     */
    @Override
    public String generateReview(Long id) {
        // 同步执行：控制器需直接返回复盘内容，且权限校验依赖请求线程的 UserContext（异步线程无法继承 ThreadLocal）
        checkOwnership(id);
        String review = activityAgent.review(id);
        evictDetailCache(id);
        return review;
    }

    /**
     * 校验当前用户是否为活动创建人，等价于按活动管理权限校验。
     */
    @Override
    public void checkOwnership(Long activityId) {
        checkManage(activityId, "activity:manage");
    }

    /**
     * 校验管理权限：活动创建人天然放行，其余用户按 RBAC 权限编码判断。
     *
     * @throws BusinessException 活动不存在或无管理权限时抛出
     */
    @Override
    public void checkManage(Long activityId, String permissionCode) {
        Activity activity = getById(activityId);
        if (activity == null) {
            throw new BusinessException(ResultCode.NOT_FOUND);
        }
        Long currentUserId = UserContext.getCurrentUserId();
        // 活动创建人天然可管理；其余用户按 RBAC 管理权限判断
        if (currentUserId.equals(activity.getCreatorId()) || UserContext.hasPermission(permissionCode)) {
            return;
        }
        throw new BusinessException(ResultCode.FORBIDDEN, "你不是该活动的负责人，无权管理");
    }

    /**
     * 删除活动详情缓存，所有会改变详情内容写操作后调用。
     */
    @Override
    public void evictDetailCache(Long activityId) {
        redisService.delete(DETAIL_CACHE_KEY + activityId);
    }

    /**
     * 确认任务分工并按负责人发送任务通知。
     *
     * 幂等由活动上的已通知标记保证：一旦通知成功，任何人再次调用都会被拒绝，
     * 避免同一批成员收到重复通知。
     *
     * @return 已通知的负责人数量
     * @throws BusinessException 未发布、已通知过或没有可通知的任务时抛出
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public int confirmTasks(Long id) {
        // 创建者或有活动管理权限的负责人均可通知（与「有权修改的人」保持一致）
        checkManage(id, "activity:manage");
        Activity activity = getById(id);
        // 状态互斥：任务必须先经发起人确认发布，才能通知成员
        if (!Objects.equals(activity.getStatus(), 2)) {
            throw new BusinessException(ResultCode.PRECONDITION_FAILED, "请先确认并发布 AI 生成的内容，再通知成员");
        }
        // 全局只允许通知一次：只要有人通知过，其余管理者同样不能再通知（按钮同步置灰）
        if (Integer.valueOf(1).equals(activity.getTasksNotified())) {
            throw new BusinessException(ResultCode.PRECONDITION_FAILED, "任务分工已通知成员，请勿重复通知");
        }
        List<TaskAssignment> tasks = taskService.listByActivity(id);
        if (tasks.isEmpty()) {
            throw new BusinessException(ResultCode.PRECONDITION_FAILED, "当前活动还没有任务分工，无法确认");
        }
        // 按负责人分组（跳过未指定负责人的任务）
        Map<Long, List<TaskAssignment>> byAssignee = tasks.stream()
                .filter(t -> t.getAssigneeId() != null)
                .collect(Collectors.groupingBy(TaskAssignment::getAssigneeId));
        if (byAssignee.isEmpty()) {
            throw new BusinessException(ResultCode.PRECONDITION_FAILED, "所有任务都未指定负责人，无法通知");
        }
        String activityTitle = activity.getTitle();
        byAssignee.forEach((assigneeId, myTasks) -> {
            StringBuilder content = new StringBuilder();
            content.append("你在活动「").append(activityTitle).append("」中被分配了 ")
                    .append(myTasks.size()).append(" 项任务：\n");
            int index = 1;
            for (TaskAssignment t : myTasks) {
                content.append(index++).append(". ").append(t.getTitle());
                if (t.getDeadline() != null) {
                    content.append("（截止：").append(t.getDeadline()
                            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))).append("）");
                }
                content.append("\n");
                if (t.getDescription() != null && !t.getDescription().isBlank()) {
                    content.append("   交付要求：").append(t.getDescription()).append("\n");
                }
            }
            content.append("请及时查看「任务分工」并按时完成。");
            messageService.send(assigneeId, "活动任务通知：" + activityTitle, content.toString(), id,
                    MessageType.TASK_ASSIGNED);
        });
        // 记录已通知标志，防止任何人重复通知（同时让前端按钮置灰）
        activity.setTasksNotified(1);
        updateById(activity);
        evictDetailCache(id);
        log.info("[活动] 分工已确认并通知, activityId={}, notified={}", id, byAssignee.size());
        return byAssignee.size();
    }

    /**
     * 活动创建成功后通知被勾选的成员：已参与该活动。
     *
     * 发起人可以选择自己作为成员，但无需给自己发「已参与」通知，因此跳过创建人；
     * 通知失败只记录日志，不影响活动创建结果。
     */
    private void notifyMembersJoined(Activity activity, List<Long> memberIds) {
        if (memberIds == null || memberIds.isEmpty()) {
            return;
        }
        String title = activity.getTitle() == null ? "活动" : activity.getTitle();
        for (Long memberId : new LinkedHashSet<>(memberIds)) {
            // 跳过空值与发起人本人：自己的活动不需要「你已参与」的提醒
            if (memberId == null || memberId.equals(activity.getCreatorId())) {
                continue;
            }
            try {
                messageService.send(memberId,
                        "活动参与通知：" + title,
                        "你已参与活动「" + title + "」，可在「我的参与」中查看活动详情。",
                        activity.getId(), MessageType.ACTIVITY_JOINED);
            } catch (Exception e) {
                log.warn("[活动] 参与通知发送失败, activityId={}, userId={}", activity.getId(), memberId, e);
            }
        }
    }

    /**
     * 查询活动全部参与成员：创建人 + 勾选成员，按 ID 去重。
     *
     * 使用 LinkedHashSet 去重并保持顺序，站内通知按此顺序依次发送。
     */
    @Override
    public List<Long> listMemberIds(Long activityId) {
        Activity activity = getById(activityId);
        return activity == null ? new ArrayList<>() : mergeMemberIds(activity);
    }

    /**
     * 汇总创建人与勾选成员，按 ID 去重并保持顺序。
     */
    private List<Long> mergeMemberIds(Activity activity) {
        // 创建人天然参与，再合并创建时勾选的成员，使用 LinkedHashSet 去重并保持顺序
        Set<Long> memberIds = new LinkedHashSet<>();
        if (activity.getCreatorId() != null) {
            memberIds.add(activity.getCreatorId());
        }
        memberIds.addAll(parseMemberIds(activity.getMemberIds()));
        return new ArrayList<>(memberIds);
    }

    /**
     * 解析成员 ID 的 JSON 数组为昵称列表，用于详情页展示成员姓名。
     */
    private List<String> resolveMemberNames(String memberIdsJson) {
        List<Long> ids = parseMemberIds(memberIdsJson);
        if (ids.isEmpty()) {
            return new ArrayList<>();
        }
        return userService.listByIds(ids).stream()
                .map(u -> u.getNickname() == null ? u.getUsername() : u.getNickname())
                .collect(Collectors.toList());
    }

    /**
     * 按用户 ID 查询昵称，用于详情页展示创建人；用户不存在时返回 null。
     */
    private String resolveUserName(Long userId) {
        if (userId == null) {
            return null;
        }
        User user = userService.getById(userId);
        if (user == null) {
            return null;
        }
        return user.getNickname() == null ? user.getUsername() : user.getNickname();
    }

    /**
     * 解析 member_ids JSON 数组，异常时返回空列表。
     *
     * 数据异常不应阻断详情展示，因此这里兜底降级而非抛异常。
     */
    private List<Long> parseMemberIds(String memberIdsJson) {
        if (memberIdsJson == null || memberIdsJson.isBlank()) {
            return new ArrayList<>();
        }
        try {
            return cn.hutool.json.JSONUtil.toList(memberIdsJson, Long.class);
        } catch (Exception e) {
            log.warn("[活动] 解析成员ID失败: {}", memberIdsJson, e);
            return new ArrayList<>();
        }
    }

    /**
     * 状态码转中文标签，仅用于拼装错误提示，与前端展示文案保持同一套术语。
     */
    private String activityStatusLabel(Integer s) {
        if (s == null)
            return "未知";
        return switch (s) {
            case 0 -> "待策划";
            case 1 -> "策划中";
            case 2 -> "进行中";
            case 3 -> "已完成";
            case 4 -> "已取消";
            case 5 -> "待确认";
            default -> "未知";
        };
    }
}
