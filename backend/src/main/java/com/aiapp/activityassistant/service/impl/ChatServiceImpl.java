package com.aiapp.activityassistant.service.impl;

import cn.hutool.core.util.IdUtil;
import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.FileSignatureUtils;
import com.aiapp.activityassistant.config.MediaUrlSigner;
import com.aiapp.activityassistant.dto.ChatMessageDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ChatMessage;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ChatMessageMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.ChatService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.aiapp.activityassistant.vo.FileUploadVO;
import com.aiapp.activityassistant.ws.ChatOfflineQueue;
import com.aiapp.activityassistant.ws.ChatWsTicketService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 业务实现：活动群聊领域的具体逻辑（权限校验、媒体上传、Redis 缓存与批量落库）。
 *
 * 聊天记录采用「Redis 优先 + 数据库持久化」：每个活动在 Redis 中维护最近消息列表
 * （{@code activity:chat:history:{activityId}}），只保留最近 {@value #MAX_HISTORY} 条并设置 7 天过期；
 * 发送时同时把消息写入待入库缓冲（{@code activity:chat:pending}），
 * 由定时任务调用 {@link #flushPendingMessages()} 批量写入 chat_message 表。
 * 读取时优先取 Redis 最近消息，缓存过期或数据不足时回源数据库补齐。
 * 图片与语音文件落盘到上传目录的 {@code chat-media} 子目录，不单独建库记录。
 * 实时推送由 {@code ChatSocketHandler} 负责，不在线成员的消息则由
 * {@link ChatOfflineQueue} 暂存在其个人队列中，重新连接时补发。
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ChatServiceImpl implements ChatService {

    /** 消息类型：文本 */
    private static final String TYPE_TEXT = "text";
    /** 消息类型：图片 */
    private static final String TYPE_IMAGE = "image";
    /** 消息类型：语音 */
    private static final String TYPE_VOICE = "voice";

    /** 单次最多拉取条数，防止前端传大数 */
    private static final int MAX_LIMIT = 100;
    /** 单条消息文本最大长度，与 ChatMessageDTO 的 @Size 校验保持一致 */
    private static final int MAX_CONTENT_LENGTH = 500;
    /** 每个活动在 Redis 中保留的最近消息条数 */
    private static final int MAX_HISTORY = 200;
    /** 聊天历史过期时间：聊天记录是临时数据，7 天后自动清理 */
    private static final Duration HISTORY_TTL = Duration.ofDays(7);

    /** Redis 聊天历史键前缀：activity:chat:history:{activityId} */
    private static final String HISTORY_KEY_PREFIX = "activity:chat:history:";
    /** Redis 待入库缓冲键：全局一个列表，消息体自带活动 ID，由定时任务批量消费 */
    private static final String PENDING_KEY = "activity:chat:pending";
    /** 单次批量落库的最大条数，避免一轮任务占用数据库太久 */
    private static final int PERSIST_BATCH_SIZE = 500;
    /** 待入库缓冲过期时间：与聊天历史一致，防止任务长时间停止后无限堆积 */
    private static final Duration PENDING_TTL = Duration.ofDays(7);
    /** 聊天媒体子目录（相对 app.upload-dir），与活动资料目录分开，避免混在一起 */
    private static final String MEDIA_DIR = "chat-media";
    /** 媒体目录按月分目录，便于清理与排查 */
    private static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyyMM");

    /** 图片大小上限：2MB，配合前端压缩，保证「小图片」即传即发 */
    private static final long MAX_IMAGE_SIZE = 2L * 1024 * 1024;
    /** 语音大小上限：5MB，约可容纳 1 分钟左右的 webm/ogg 录音 */
    private static final long MAX_VOICE_SIZE = 5L * 1024 * 1024;

    /** 允许的图片扩展名 */
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("jpg", "jpeg", "png", "webp", "gif");
    /** 允许的语音扩展名（浏览器录音常见格式） */
    private static final Set<String> VOICE_EXTENSIONS = Set.of("webm", "ogg", "mp3", "m4a", "wav");

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final ActivityService activityService;
    private final UserService userService;
    private final MessageService messageService;
    private final MediaUrlSigner mediaUrlSigner;
    private final ChatWsTicketService chatWsTicketService;
    private final ChatOfflineQueue chatOfflineQueue;
    private final ChatMessageMapper chatMessageMapper;

    /** 上传根目录：与文件服务共用，静态映射为 /uploads/** */
    @Value("${app.upload-dir:uploads}")
    private String uploadDir;

    /**
     * 拉取活动最近的聊天记录，按时间正序返回。
     *
     * Redis 列表按新消息在表头存放，取最近 N 条后反转为时间正序；
     * 缓存不足时再查数据库补齐，保证实例重启或缓存过期后历史仍可查看。
     *
     * @param activityId 活动 ID
     * @param limit      拉取条数，服务端会收敛到 1-{@value #MAX_LIMIT}
     * @return 按发送时间正序排列的消息列表
     */
    @Override
    public List<ChatMessageVO> list(Long activityId, int limit) {
        // 创建人 / 参与成员 / 有管理权限的人才能看聊天记录
        activityService.checkAccess(activityId);

        int size = Math.min(Math.max(limit, 1), MAX_LIMIT);
        List<ChatMessageVO> cached = readHistory(activityId, size);
        if (cached.size() >= size) {
            // 缓存已满足本次拉取，直接返回，避免无谓的数据库查询
            return cached;
        }
        // 先放数据库记录，再用 Redis 缓存覆盖同 ID 记录：缓存内容更新，同时完成去重
        Map<Long, ChatMessageVO> merged = new LinkedHashMap<>();
        for (ChatMessage persisted : loadPersisted(activityId, size)) {
            merged.put(persisted.getId(), toVO(persisted));
        }
        for (ChatMessageVO message : cached) {
            merged.put(message.getId(), message);
        }
        // 合并后统一按发送时间升序，只保留最新的 size 条
        List<ChatMessageVO> messages = new ArrayList<>(merged.values());
        messages.sort(Comparator.comparing(ChatMessageVO::getCreateTime,
                Comparator.nullsLast(Comparator.naturalOrder())));
        return messages.size() > size
                ? new ArrayList<>(messages.subList(messages.size() - size, messages.size()))
                : messages;
    }

    /**
     * 发送消息：校验入参 → 组装消息 → 写 Redis → 补未读提醒 → 写离线队列。
     *
     * 文本消息要求内容非空，图片/语音消息要求已上传媒体地址；
     * Redis 写入失败只告警，不影响消息实时送达与本次返回；
     * 待入库缓冲由定时任务 {@code ChatMessagePersistScheduler} 批量落库。
     *
     * @param activityId 活动 ID
     * @param dto        消息类型、正文与媒体地址
     * @return 组装完成并已写入 Redis 的消息视图
     */
    @Override
    public ChatMessageVO send(Long activityId, ChatMessageDTO dto) {
        activityService.checkAccess(activityId);

        // 1. 归一化入参并校验：文本必须有正文，媒体消息必须有访问地址
        String type = normalizeType(dto.getType());
        String content = dto.getContent() == null ? "" : dto.getContent().trim();
        String mediaUrl = dto.getMediaUrl() == null ? "" : dto.getMediaUrl().trim();

        if (TYPE_TEXT.equals(type) && content.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "消息内容不能为空");
        }
        if (!TYPE_TEXT.equals(type) && mediaUrl.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请先上传图片或语音");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "消息内容不能超过 " + MAX_CONTENT_LENGTH + " 字");
        }

        // 2. 组装消息：ID 使用雪花算法，发送人昵称取当前快照
        Long userId = UserContext.getCurrentUserId();
        User user = userService.getById(userId);

        ChatMessageVO message = new ChatMessageVO();
        message.setId(IdUtil.getSnowflakeNextId());
        message.setActivityId(activityId);
        message.setSenderId(userId);
        message.setSenderName(user.getNickname() == null || user.getNickname().isBlank()
                ? user.getUsername() : user.getNickname());
        message.setType(type);
        message.setContent(content);
        message.setMediaUrl(mediaUrl.isEmpty() ? null : mediaUrl);
        message.setDuration(TYPE_VOICE.equals(type) ? dto.getDuration() : null);
        message.setCreateTime(LocalDateTime.now());

        // 3. 只序列化一次，历史缓存与待入库缓冲共用同一份 JSON
        String payload = serialize(message);
        saveHistory(activityId, payload);
        enqueueForPersist(payload);

        // 4. 成员名单只查一次，「站内未读提醒」和「离线队列」共用
        List<Long> memberIds = activityService.listMemberIds(activityId);
        notifyUnreadMembers(activityId, userId, message.getSenderName(), summaryOf(message), memberIds);

        // 5. 不在线成员写入个人离线队列，重新连接时由 ChatSocketHandler 补发
        chatOfflineQueue.enqueueOffline(activityId, memberIds, userId, message);
        return message;
    }

    /**
     * 上传聊天媒体：校验活动权限、类型与大小后落盘，只返回访问地址，不建数据库记录。
     *
     * 图片限 2MB、语音限 5MB；扩展名白名单与前端压缩配合，
     * 既满足「随手发小图/短语音」，又避免上传目录被大文件占满。
     *
     * @param activityId 活动 ID
     * @param kind       媒体类型：image 图片 / voice 语音
     * @param file       上传文件
     * @return 含签名访问地址、原始文件名与文件大小的上传结果
     */
    @Override
    public FileUploadVO uploadMedia(Long activityId, String kind, MultipartFile file) {
        activityService.checkAccess(activityId);

        String mediaKind = kind == null ? "" : kind.trim().toLowerCase();
        boolean image = "image".equals(mediaKind);
        if (!image && !"voice".equals(mediaKind)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "媒体类型仅支持 image 或 voice");
        }
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择要上传的文件");
        }

        long maxSize = image ? MAX_IMAGE_SIZE : MAX_VOICE_SIZE;
        if (file.getSize() > maxSize) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    (image ? "图片" : "语音") + "不能超过 " + (maxSize / 1024 / 1024) + "MB");
        }

        String originName = StringUtils.cleanPath(
                file.getOriginalFilename() == null ? "" : file.getOriginalFilename());
        String ext = StringUtils.getFilenameExtension(originName);
        ext = ext == null ? "" : ext.toLowerCase();
        Set<String> allowed = image ? IMAGE_EXTENSIONS : VOICE_EXTENSIONS;
        if (!allowed.contains(ext)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, image
                    ? "图片仅支持 jpg/jpeg/png/webp/gif 格式"
                    : "语音仅支持 webm/ogg/mp3/m4a/wav 格式");
        }
        // 扩展名可伪造：图片再按文件头校验真实格式，避免把任意文件改名成图片上传
        if (image) {
            byte[] head;
            try (InputStream in = file.getInputStream()) {
                head = in.readNBytes(16);
            } catch (IOException e) {
                throw new BusinessException(ResultCode.SERVER_ERROR, "图片读取失败，请重试");
            }
            if (!FileSignatureUtils.matches(ext, head)) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "图片内容与扩展名不符，已拒绝上传");
            }
        }

        // 文件名随机生成，避免重名覆盖；按月分目录，便于后续批量清理
        String relative = MEDIA_DIR + "/" + LocalDateTime.now().format(MONTH_FORMAT)
                + "/" + IdUtil.fastSimpleUUID() + "." + ext;
        Path target = Paths.get(uploadDir).toAbsolutePath().normalize().resolve(relative);
        try {
            Files.createDirectories(target.getParent());
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("[聊天] 媒体文件保存失败 activityId={}", activityId, e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "文件保存失败，请重试");
        }

        String displayName = originName.isEmpty()
                ? ("聊天" + (image ? "图片" : "语音") + "." + ext) : originName;
        // 与其他文件服务保持一致：地址带 /api 上下文路径，开发代理与生产网关都能直接访问
        // 静态映射不鉴权，这里返回带签名的短期地址，避免地址外泄后被长期盗链
        return new FileUploadVO(null, displayName, file.getSize(), mediaUrlSigner.sign(relative));
    }

    /**
     * 签发 WebSocket 握手票据：把令牌从连接 URL 中移除，改用 60 秒一次性的票据。
     *
     * 票据与「当前用户 + 活动」绑定，握手时消费即失效，代理日志即使记录 URL 也无法复用。
     *
     * @param activityId 活动 ID
     * @return 一次性握手票据
     */
    @Override
    public String createWsTicket(Long activityId) {
        activityService.checkAccess(activityId);
        return chatWsTicketService.issue(UserContext.getCurrentUserId(), activityId);
    }

    // ==================== Redis 缓存与批量落库 ====================

    /**
     * 把消息写入 Redis 最近消息列表：新消息在表头，并裁剪长度、刷新过期时间。
     *
     * @param activityId 活动 ID
     * @param payload    消息 JSON；为 null 表示序列化失败，直接跳过
     */
    private void saveHistory(Long activityId, String payload) {
        if (payload == null) {
            return;
        }
        try {
            String key = historyKey(activityId);
            stringRedisTemplate.opsForList().leftPush(key, payload);
            stringRedisTemplate.opsForList().trim(key, 0, MAX_HISTORY - 1L);
            stringRedisTemplate.expire(key, HISTORY_TTL);
        } catch (Exception e) {
            // 历史写入失败不影响本次发送：实时广播仍会送达在线成员
            log.warn("[聊天] 历史消息写入失败 activityId={}", activityId, e);
        }
    }

    /**
     * 把消息追加到全局待入库缓冲，等待定时任务批量写入数据库。
     *
     * 缓冲写入失败只告警：消息仍会实时送达，只是缺少持久化副本。
     *
     * @param payload 消息 JSON；为 null 时跳过
     */
    private void enqueueForPersist(String payload) {
        if (payload == null) {
            return;
        }
        try {
            stringRedisTemplate.opsForList().leftPush(PENDING_KEY, payload);
            stringRedisTemplate.expire(PENDING_KEY, PENDING_TTL);
        } catch (Exception e) {
            log.warn("[聊天] 待入库缓冲写入失败，消息将不会持久化", e);
        }
    }

    /**
     * 批量消费待入库缓冲并写入数据库，供定时任务调用。
     *
     * 缓冲按先进先出消费；整批读取或写库失败时把原始数据回滚到队列尾部，
     * 等待下一轮重试，避免消息丢失；重复写入由 INSERT IGNORE 兜底。
     *
     * @return 实际写入数据库的条数；重复消息被忽略时可能小于本次消费条数
     */
    @Override
    public int flushPendingMessages() {
        // 1. 先进先出取出本批消息；读取异常时把已取出的消息原样放回队列
        List<String> rows = new ArrayList<>(PERSIST_BATCH_SIZE);
        try {
            for (int i = 0; i < PERSIST_BATCH_SIZE; i++) {
                String row = stringRedisTemplate.opsForList().rightPop(PENDING_KEY);
                if (row == null) {
                    break;
                }
                rows.add(row);
            }
        } catch (Exception e) {
            requeue(rows);
            log.warn("[聊天] 待入库缓冲读取失败", e);
            return 0;
        }
        if (rows.isEmpty()) {
            return 0;
        }

        // 2. 逐条反序列化；单条脏数据直接丢弃，避免阻塞整批入库
        List<ChatMessage> messages = new ArrayList<>(rows.size());
        for (String row : rows) {
            try {
                messages.add(toEntity(objectMapper.readValue(row, ChatMessageVO.class)));
            } catch (Exception e) {
                log.warn("[聊天] 待入库消息解析失败，已丢弃该条", e);
            }
        }
        if (messages.isEmpty()) {
            return 0;
        }

        // 3. 单条 SQL 批量写入；失败时整批回滚到队列，等待下一轮重试
        try {
            return chatMessageMapper.insertBatch(messages);
        } catch (Exception e) {
            requeue(rows);
            log.error("[聊天] 待入库消息批量写入失败，已回滚队列 count={}", rows.size(), e);
            return 0;
        }
    }

    /**
     * 把已出队但未入库的原始消息按原顺序放回队列尾部。
     *
     * 逆序 rightPush 后，下一轮 rightPop 仍按原发送顺序消费。
     *
     * @param rows 已出队的原始 JSON 列表，按出队顺序排列
     */
    private void requeue(List<String> rows) {
        if (rows.isEmpty()) {
            return;
        }
        try {
            for (int i = rows.size() - 1; i >= 0; i--) {
                stringRedisTemplate.opsForList().rightPush(PENDING_KEY, rows.get(i));
            }
        } catch (Exception e) {
            log.error("[聊天] 待入库消息回滚失败，可能丢失 {} 条", rows.size(), e);
        }
    }

    /**
     * 读取 Redis 最近消息并反转为时间正序。
     *
     * Redis 不可用或列表为空时返回空列表，由调用方走数据库兜底；
     * 单条脏数据跳过，不影响其余消息展示。
     *
     * @param activityId 活动 ID
     * @param size       需要读取的条数
     * @return 按发送时间正序排列的消息列表
     */
    private List<ChatMessageVO> readHistory(Long activityId, int size) {
        List<String> rows;
        try {
            rows = stringRedisTemplate.opsForList().range(historyKey(activityId), 0, size - 1);
        } catch (Exception e) {
            log.warn("[聊天] 历史消息读取失败 activityId={}", activityId, e);
            return Collections.emptyList();
        }
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<ChatMessageVO> messages = new ArrayList<>(rows.size());
        for (String row : rows) {
            try {
                messages.add(objectMapper.readValue(row, ChatMessageVO.class));
            } catch (Exception e) {
                // 单条脏数据（如历史版本格式）跳过，不影响其余记录展示；保留堆栈便于定位是哪种脏格式
                log.warn("[聊天] 历史消息解析失败 activityId={}", activityId, e);
            }
        }
        Collections.reverse(messages);
        return messages;
    }

    /**
     * 从数据库读取活动最近的聊天消息，按发送时间倒序返回。
     *
     * 倒序与 Redis 表头顺序一致，便于与缓存合并后统一排序；
     * 查询失败时返回空列表，仅使用缓存数据展示。
     *
     * @param activityId 活动 ID
     * @param size       最大读取条数
     * @return 数据库中的消息实体，按发送时间倒序
     */
    private List<ChatMessage> loadPersisted(Long activityId, int size) {
        try {
            List<ChatMessage> rows = chatMessageMapper.selectList(new LambdaQueryWrapper<ChatMessage>()
                    .eq(ChatMessage::getActivityId, activityId)
                    .orderByDesc(ChatMessage::getCreateTime)
                    .last("LIMIT " + size));
            return rows == null ? Collections.emptyList() : rows;
        } catch (Exception e) {
            log.warn("[聊天] 历史消息回源数据库失败 activityId={}", activityId, e);
            return Collections.emptyList();
        }
    }

    /**
     * 序列化消息为 JSON，历史缓存与待入库缓冲共用。
     *
     * @param message 消息视图
     * @return JSON 字符串；失败时返回 null，调用方跳过缓存与持久化
     */
    private String serialize(ChatMessageVO message) {
        try {
            return objectMapper.writeValueAsString(message);
        } catch (Exception e) {
            log.warn("[聊天] 消息序列化失败 activityId={}", message.getActivityId(), e);
            return null;
        }
    }

    /**
     * Redis 消息视图转换为数据库实体。
     *
     * 发送时间沿用消息创建时间，更新时间与删除标记一并补齐，便于批量 SQL 直接写入。
     *
     * @param message 消息视图
     * @return 待入库实体
     */
    private ChatMessage toEntity(ChatMessageVO message) {
        ChatMessage entity = new ChatMessage();
        entity.setId(message.getId());
        entity.setActivityId(message.getActivityId());
        entity.setSenderId(message.getSenderId());
        entity.setSenderName(message.getSenderName());
        entity.setType(message.getType());
        entity.setContent(message.getContent());
        entity.setMediaUrl(message.getMediaUrl());
        entity.setDuration(message.getDuration());
        entity.setCreateTime(message.getCreateTime());
        entity.setUpdateTime(message.getCreateTime());
        entity.setDeleted(0);
        return entity;
    }

    /**
     * 数据库实体转换为消息视图，字段与发送时的原始消息保持一致。
     *
     * @param message 数据库实体
     * @return 消息视图
     */
    private ChatMessageVO toVO(ChatMessage message) {
        ChatMessageVO vo = new ChatMessageVO();
        vo.setId(message.getId());
        vo.setActivityId(message.getActivityId());
        vo.setSenderId(message.getSenderId());
        vo.setSenderName(message.getSenderName());
        vo.setType(message.getType());
        vo.setContent(message.getContent());
        vo.setMediaUrl(message.getMediaUrl());
        vo.setDuration(message.getDuration());
        vo.setCreateTime(message.getCreateTime());
        return vo;
    }

    // ==================== 未读提醒与消息类型 ====================

    /**
     * 给活动内其他成员发送讨论未读提醒。
     * 发送人不需要提醒；同一活动已有未读讨论提醒时由 MessageService 去重。
     *
     * @param memberIds 活动全部成员（含发送人），由调用方查询后复用，避免重复查库
     */
    private void notifyUnreadMembers(Long activityId, Long senderId, String senderName, String content,
                                     List<Long> memberIds) {
        Activity activity = activityService.getById(activityId);
        if (activity == null) {
            return;
        }
        String activityTitle = activity.getTitle() == null ? "活动" : activity.getTitle();
        for (Long memberId : memberIds) {
            if (memberId == null || memberId.equals(senderId)) {
                continue;
            }
            try {
                messageService.sendDiscussionNotice(memberId, activityId, activityTitle, senderName, content);
            } catch (Exception e) {
                log.warn("[讨论] 未读提醒发送失败, activityId={}, userId={}", activityId, memberId, e);
            }
        }
    }

    /** 未读提醒正文：媒体消息用「[图片]」「[语音]」占位，附带可选说明文字 */
    private String summaryOf(ChatMessageVO message) {
        return switch (message.getType()) {
            case TYPE_IMAGE -> message.getContent().isEmpty() ? "[图片]" : "[图片] " + message.getContent();
            case TYPE_VOICE -> message.getContent().isEmpty() ? "[语音]" : "[语音] " + message.getContent();
            default -> message.getContent();
        };
    }

    /** 归一化消息类型：缺省按文本处理，未知类型直接拒绝 */
    private String normalizeType(String type) {
        if (type == null || type.isBlank()) {
            return TYPE_TEXT;
        }
        String normalized = type.trim().toLowerCase();
        if (TYPE_TEXT.equals(normalized) || TYPE_IMAGE.equals(normalized) || TYPE_VOICE.equals(normalized)) {
            return normalized;
        }
        throw new BusinessException(ResultCode.PARAM_ERROR, "不支持的消息类型");
    }

    /** 拼接活动聊天历史的 Redis key：activity:chat:history:{activityId} */
    private String historyKey(Long activityId) {
        return HISTORY_KEY_PREFIX + activityId;
    }
}
