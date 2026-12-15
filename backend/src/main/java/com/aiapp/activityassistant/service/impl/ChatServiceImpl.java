package com.aiapp.activityassistant.service.impl;

import cn.hutool.core.util.IdUtil;
import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.FileSignatureUtils;
import com.aiapp.activityassistant.config.MediaUrlSigner;
import com.aiapp.activityassistant.dto.ChatMessageDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.ChatService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.aiapp.activityassistant.vo.FileUploadVO;
import com.aiapp.activityassistant.ws.ChatWsTicketService;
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
import java.util.List;
import java.util.Set;

/**
 * 业务实现：活动群聊领域的具体逻辑（权限校验、媒体上传、Redis 历史读写）。
 *
 * 聊天记录不落数据库：每个活动在 Redis 中维护一个最近消息列表
 * （{@code activity:chat:history:{activityId}}），只保留最近 {@value #MAX_HISTORY} 条并设置 7 天过期，
 * 避免长期累积；图片与语音文件落盘到上传目录的 {@code chat-media} 子目录，同样不建库记录。
 * 实时推送由 {@code ChatSocketHandler} 负责。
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
    /** 每个活动在 Redis 中保留的最近消息条数 */
    private static final int MAX_HISTORY = 200;
    /** 聊天历史过期时间：聊天记录是临时数据，7 天后自动清理 */
    private static final Duration HISTORY_TTL = Duration.ofDays(7);

    /** Redis 聊天历史键前缀：activity:chat:history:{activityId} */
    private static final String HISTORY_KEY_PREFIX = "activity:chat:history:";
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

    /** 上传根目录：与文件服务共用，静态映射为 /uploads/** */
    @Value("${app.upload-dir:uploads}")
    private String uploadDir;

    /**
     * 拉取活动最近的聊天记录，按时间正序返回。
     *
     * Redis 列表按新消息在表头存放，取最近 N 条后反转为时间正序，
     * 与前端页面从上到下的展示顺序一致。
     */
    @Override
    public List<ChatMessageVO> list(Long activityId, int limit) {
        // 创建人 / 参与成员 / 有管理权限的人才能看聊天记录
        activityService.checkAccess(activityId);

        int size = Math.min(Math.max(limit, 1), MAX_LIMIT);
        List<String> rows = stringRedisTemplate.opsForList().range(historyKey(activityId), 0, size - 1);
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
     * 发送消息并写入 Redis 最近消息列表。
     *
     * 文本消息要求内容非空；图片与语音消息要求已上传媒体地址。
     * 写历史失败只告警不阻断发送结果（实时广播仍会发出），
     * 未读提醒失败同样只告警。
     */
    @Override
    public ChatMessageVO send(Long activityId, ChatMessageDTO dto) {
        activityService.checkAccess(activityId);

        String type = normalizeType(dto.getType());
        String content = dto.getContent() == null ? "" : dto.getContent().trim();
        String mediaUrl = dto.getMediaUrl() == null ? "" : dto.getMediaUrl().trim();

        if (TYPE_TEXT.equals(type) && content.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "消息内容不能为空");
        }
        if (!TYPE_TEXT.equals(type) && mediaUrl.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请先上传图片或语音");
        }
        if (content.length() > 500) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "消息内容不能超过 500 字");
        }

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

        saveHistory(activityId, message);
        // 给未读的其他成员补一条站内提醒；媒体消息用占位文案代替正文
        notifyUnreadMembers(activityId, userId, message.getSenderName(), summaryOf(message));
        return message;
    }

    /**
     * 上传聊天媒体：校验活动权限、类型与大小后落盘，只返回访问地址，不建数据库记录。
     *
     * 图片限 2MB、语音限 5MB；扩展名白名单与前端压缩配合，
     * 既满足「随手发小图/短语音」，又避免上传目录被大文件占满。
     */
    @Override
    public FileUploadVO uploadMedia(Long activityId, String kind, MultipartFile file) {
        activityService.checkAccess(activityId);

        boolean image = "image".equalsIgnoreCase(kind == null ? "" : kind.trim());
        if (!image && !"voice".equalsIgnoreCase(kind == null ? "" : kind.trim())) {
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
     */
    @Override
    public String createWsTicket(Long activityId) {
        activityService.checkAccess(activityId);
        return chatWsTicketService.issue(UserContext.getCurrentUserId(), activityId);
    }

    /** 把消息写入 Redis 最近消息列表：新消息在表头，并裁剪长度、刷新过期时间 */
    private void saveHistory(Long activityId, ChatMessageVO message) {
        try {
            String key = historyKey(activityId);
            stringRedisTemplate.opsForList().leftPush(key, objectMapper.writeValueAsString(message));
            stringRedisTemplate.opsForList().trim(key, 0, MAX_HISTORY - 1);
            stringRedisTemplate.expire(key, HISTORY_TTL);
        } catch (Exception e) {
            // 历史写入失败不影响本次发送：实时广播仍会送达在线成员
            log.warn("[聊天] 历史消息写入失败 activityId={}", activityId, e);
        }
    }

    /**
     * 给活动内其他成员发送讨论未读提醒。
     * 发送人不需要提醒；同一活动已有未读讨论提醒时由 MessageService 去重。
     */
    private void notifyUnreadMembers(Long activityId, Long senderId, String senderName, String content) {
        Activity activity = activityService.getById(activityId);
        if (activity == null) {
            return;
        }
        String activityTitle = activity.getTitle() == null ? "活动" : activity.getTitle();
        for (Long memberId : activityService.listMemberIds(activityId)) {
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

    private String historyKey(Long activityId) {
        return HISTORY_KEY_PREFIX + activityId;
    }
}
