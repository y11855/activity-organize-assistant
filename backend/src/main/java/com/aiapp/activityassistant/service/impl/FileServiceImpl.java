package com.aiapp.activityassistant.service.impl;

import cn.hutool.core.util.IdUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.common.utils.FileSignatureUtils;
import com.aiapp.activityassistant.config.MediaUrlSigner;
import com.aiapp.activityassistant.dto.ChunkInitDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ActivityFile;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ActivityFileMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.FileService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ActivityFileVO;
import com.aiapp.activityassistant.vo.ChunkInitVO;
import com.aiapp.activityassistant.vo.ChunkStatusVO;
import com.aiapp.activityassistant.vo.FileUploadVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 业务实现：活动资料文件服务（小文件直传 + 大文件分片上传，含断点续传与 SHA-256 校验）。
 *
 * 存储布局（都相对 app.upload-dir）：
 *
 * activity-files/{yyyyMM}/{uuid}.{ext}   合并/直传后的最终文件
 * chunks/{uploadId}/meta.json            分片上传会话元数据
 * chunks/{uploadId}/{index}.part         单个分片
 *
 * 分片上传流程：init 建会话 → 客户端查 status 跳过已传分片 → 逐片上传（服务端校验 SHA-256）
 * → merge 按序合并并整体校验。任一环节失败都只影响单个分片，客户端重传该片即可。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileServiceImpl implements FileService {

    /** 文件类型白名单：可执行脚本等一律拒绝 */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
            "ppt", "pptx", "doc", "docx", "xls", "xlsx", "csv", "pdf", "txt", "md", "zip",
            "jpg", "jpeg", "png", "webp", "gif", "mp4", "mov");

    private static final String FILE_DIR = "activity-files";
    private static final String CHUNK_DIR = "chunks";
    private static final String META_FILE = "meta.json";
    private static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyyMM");

    private final ActivityFileMapper fileMapper;
    private final UserService userService;
    private final ActivityService activityService;
    private final MessageService messageService;
    private final MediaUrlSigner mediaUrlSigner;

    @Value("${app.upload-dir:uploads}")
    private String uploadDir;

    @Value("${app.chunk-size:2097152}")
    private long chunkSize;

    @Value("${app.direct-max-size:5242880}")
    private long directMaxSize;

    @Value("${app.max-file-size:1073741824}")
    private long maxFileSize;

    /**
     * 小文件直传：校验大小、扩展名与活动访问权限，落盘后建记录并通知活动成员。
     *
     * activityId 为空时（如问卷封面）只落盘不建记录，因此不校验活动权限；
     * 文件大小超过直传阈值时要求改走分片上传。
     *
     * @throws BusinessException 文件为空、超限、类型不允许或无权访问活动时抛出
     */
    @Override
    public FileUploadVO upload(Long activityId, String name, String description, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择要上传的文件");
        }
        if (file.getSize() > directMaxSize) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "单个文件超过 " + readableSize(directMaxSize) + "，请使用分片上传");
        }
        if (activityId != null) {
            activityService.checkAccess(activityId);
        }
        // 文件名称可自定义；未填写时沿用原始文件名
        String fileOriginName = sanitizeName(file.getOriginalFilename());
        String displayName = (name == null || name.isBlank()) ? fileOriginName : sanitizeName(name);
        String ext = extOf(fileOriginName);
        checkExtension(ext);
        // 扩展名可伪造：再按文件头校验真实类型，避免改名绕过白名单
        if (!FileSignatureUtils.matches(ext, headOf(file))) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件内容与扩展名不符，已拒绝上传");
        }

        StoredFile stored;
        try (InputStream in = file.getInputStream()) {
            stored = store(ext, in);
        } catch (IOException e) {
            log.error("[资料上传] 保存失败", e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "文件保存失败，请重试");
        }

        ActivityFile record = null;
        if (activityId != null) {
            record = new ActivityFile();
            record.setActivityId(activityId);
            record.setUploaderId(UserContext.getCurrentUserId());
            record.setName(displayName);
            record.setDescription(trimDescription(description));
            record.setExt(ext);
            record.setSize(stored.size);
            record.setSha256(stored.sha256);
            record.setStoragePath(stored.relativePath);
            fileMapper.insert(record);
            notifyMembers(record);
        }
        log.info("[资料上传] {} 直传成功，{}", displayName, stored.size);
        return new FileUploadVO(record == null ? null : record.getId(), displayName, stored.size,
                urlOf(stored.relativePath));
    }

    /**
     * 初始化分片上传会话：校验权限与文件大小，生成 uploadId 并写入会话元数据。
     *
     * 分片大小由服务端统一下发，客户端必须按此切分，否则合并时大小校验不通过。
     */
    @Override
    public ChunkInitVO initChunk(ChunkInitDTO dto) {
        activityService.checkAccess(dto.getActivityId());
        String name = sanitizeName(dto.getFileName());
        String ext = extOf(name);
        checkExtension(ext);
        if (dto.getFileSize() > maxFileSize) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "文件超过 " + readableSize(maxFileSize) + "，无法上传");
        }

        // 秒传：客户端带着整文件指纹而来时，先看同一活动下是否已有相同内容，命中就不再建会话
        String fileSha256 = normalizeSha256(dto.getFileSha256());
        if (fileSha256 != null) {
            ActivityFile reused = findSameFile(dto.getActivityId(), dto.getFileSize(), fileSha256);
            if (reused != null) {
                log.info("[分片上传] 命中秒传 {}，复用文件 {}", fileSha256, reused.getId());
                return new ChunkInitVO(null, chunkSize, 0, true, reused.getId());
            }
        }

        long size = chunkSize;
        int totalChunks = (int) ((dto.getFileSize() + size - 1) / size);
        String uploadId = IdUtil.fastSimpleUUID();
        Path dir = chunkDir(uploadId);
        try {
            Files.createDirectories(dir);
            JSONObject meta = new JSONObject()
                    .set("activityId", dto.getActivityId())
                    .set("uploaderId", UserContext.getCurrentUserId())
                    .set("fileName", name)
                    .set("description", trimDescription(dto.getDescription()))
                    .set("fileSize", dto.getFileSize())
                    .set("chunkSize", size)
                    .set("totalChunks", totalChunks);
            // 记下客户端声明的整文件指纹，合并后据此校验拼接结果
            if (fileSha256 != null) {
                meta.set("sha256", fileSha256);
            }
            writeMeta(uploadId, meta);
        } catch (IOException e) {
            log.error("[分片上传] 初始化失败", e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "初始化上传失败");
        }
        log.info("[分片上传] 创建会话 {}，共 {} 片，每片 {} 字节", uploadId, totalChunks, size);
        return new ChunkInitVO(uploadId, size, totalChunks, false, null);
    }

    /**
     * 查询上传会话进度：已上传分片序号、是否已合并，供客户端断点续传。
     */
    @Override
    public ChunkStatusVO chunkStatus(String uploadId) {
        JSONObject meta = readMeta(uploadId);
        ChunkStatusVO vo = new ChunkStatusVO();
        vo.setUploadId(uploadId);
        vo.setFileName(meta.getStr("fileName"));
        vo.setFileSize(meta.getLong("fileSize"));
        vo.setChunkSize(meta.getLong("chunkSize"));
        vo.setTotalChunks(meta.getInt("totalChunks"));
        vo.setUploadedChunks(uploadedChunks(uploadId, meta.getInt("totalChunks")));
        vo.setMerged(meta.getLong("fileId") != null);
        return vo;
    }

    /**
     * 上传单个分片：校验大小为服务端切分值，并重算 SHA-256 与客户端声明值比对。
     *
     * 校验失败只影响该分片，客户端重传该片即可，不影响其他已上传分片。
     *
     * @throws BusinessException 会话不存在、越权、序号越界或校验失败时抛出
     */
    @Override
    public void uploadChunk(String uploadId, int index, String sha256, MultipartFile chunk) {
        JSONObject meta = readMeta(uploadId);
        requireSessionOwner(meta);
        long size = meta.getLong("chunkSize");
        int totalChunks = meta.getInt("totalChunks");
        if (index < 0 || index >= totalChunks) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "分片序号越界");
        }
        if (chunk == null || chunk.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "分片内容为空");
        }
        long expectedSize = Math.min(size, meta.getLong("fileSize") - (long) index * size);
        byte[] bytes;
        try {
            bytes = chunk.getBytes();
        } catch (IOException e) {
            throw new BusinessException(ResultCode.SERVER_ERROR, "读取分片失败");
        }
        if (bytes.length != expectedSize) {
            throw new BusinessException(ResultCode.CHUNK_CHECKSUM_MISMATCH,
                    "第 " + (index + 1) + " 片大小不符，需要重传");
        }
        // 分块损坏检测：服务端重新计算 SHA-256，与客户端声明的值比对
        if (sha256 == null || !sha256.equalsIgnoreCase(sha256Hex(bytes))) {
            throw new BusinessException(ResultCode.CHUNK_CHECKSUM_MISMATCH,
                    "第 " + (index + 1) + " 片校验失败，需要重传");
        }
        Path target = chunkDir(uploadId).resolve(index + ".part");
        try {
            Files.write(target, bytes);
        } catch (IOException e) {
            log.error("[分片上传] 写入分片失败 {}", index, e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "分片保存失败，请重传该片");
        }
    }

    /**
     * 合并分片为最终文件，并生成文件记录、通知活动成员。
     *
     * 幂等：会话元数据里已记录 fileId 时直接返回已有记录，重复合并不会产生第二条数据。
     * 合并时边写边算 SHA-256，得到整文件指纹；合并成功后只清理分片正文，保留会话元数据。
     *
     * @throws BusinessException 会话不存在、越权、分片缺失或合并失败时抛出
     */
    @Override
    public ActivityFileVO merge(String uploadId) {
        JSONObject meta = readMeta(uploadId);
        requireSessionOwner(meta);
        Long fileId = meta.getLong("fileId");
        if (fileId != null) {
            ActivityFile existing = fileMapper.selectById(fileId);
            if (existing != null) {
                return toVO(existing, uploaderName(existing.getUploaderId()), creatorIdOf(existing.getActivityId()));
            }
        }
        activityService.checkAccess(meta.getLong("activityId"));

        int totalChunks = meta.getInt("totalChunks");
        List<Integer> missing = new ArrayList<>();
        for (int i = 0; i < totalChunks; i++) {
            if (!Files.exists(chunkDir(uploadId).resolve(i + ".part"))) {
                missing.add(i + 1);
            }
        }
        if (!missing.isEmpty()) {
            throw new BusinessException(ResultCode.CHUNK_NOT_COMPLETE,
                    "缺少分片 " + missing + "，请补传后再合并");
        }

        String name = meta.getStr("fileName");
        String ext = extOf(name);
        Path target = finalPath(ext);
        MessageDigest digest = sha256Digest();
        try {
            Files.createDirectories(target.getParent());
            try (OutputStream out = new DigestOutputStream(Files.newOutputStream(target), digest)) {
                for (int i = 0; i < totalChunks; i++) {
                    try (InputStream in = Files.newInputStream(chunkDir(uploadId).resolve(i + ".part"))) {
                        in.transferTo(out);
                    }
                }
            }
        } catch (IOException e) {
            log.error("[分片上传] 合并失败 {}", uploadId, e);
            throw new BusinessException(ResultCode.SERVER_ERROR, "合并分片失败，请重试");
        }

        // 分片上传是绕过扩展名校验的另一条路径，合并后同样按文件头校验真实类型
        if (!FileSignatureUtils.matches(ext, headOf(target))) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException e) {
                log.warn("[分片上传] 非法文件清理失败 {}", target, e);
            }
            throw new BusinessException(ResultCode.PARAM_ERROR, "文件内容与扩展名不符，已拒绝上传");
        }

        ActivityFile record = new ActivityFile();
        record.setActivityId(meta.getLong("activityId"));
        record.setUploaderId(meta.getLong("uploaderId"));
        record.setName(name);
        record.setDescription(trimDescription(meta.getStr("description")));
        record.setExt(ext);
        record.setSize(meta.getLong("fileSize"));
        // 初始化时声明过整文件指纹：合并结果必须一致，否则说明分片被篡改或传输损坏
        String actualSha256 = HexFormat.of().formatHex(digest.digest());
        String declaredSha256 = meta.getStr("sha256");
        if (declaredSha256 != null && !declaredSha256.equalsIgnoreCase(actualSha256)) {
            try {
                Files.deleteIfExists(target);
            } catch (IOException e) {
                log.warn("[分片上传] 校验失败后的文件清理失败 {}", target, e);
            }
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "文件校验失败：合并结果与上传前声明的指纹不一致，请重新上传");
        }
        record.setSha256(actualSha256);
        record.setStoragePath(relativeOf(target).toString());
        fileMapper.insert(record);
        notifyMembers(record);

        // 记录已合并：保留 meta（其中的 fileId 让重复合并幂等、让续传查询知道已完成），只清理分片文件
        meta.set("fileId", record.getId());
        try {
            writeMeta(uploadId, meta);
            deleteChunkParts(uploadId);
        } catch (IOException e) {
            log.warn("[分片上传] 清理分片文件失败 {}", uploadId, e);
        }
        log.info("[分片上传] 合并完成 {}，{}，SHA-256 {}", name, record.getSize(), record.getSha256());
        return toVO(record, uploaderName(record.getUploaderId()), creatorIdOf(record.getActivityId()));
    }

    /**
     * 查询活动下的文件列表，含上传人姓名与当前用户的删除权限标记。
     */
    @Override
    public List<ActivityFileVO> listByActivity(Long activityId) {
        activityService.checkAccess(activityId);
        List<ActivityFile> files = listEntitiesByActivity(activityId);
        if (files.isEmpty()) {
            return List.of();
        }
        Long creatorId = creatorIdOf(activityId);
        Map<Long, String> nameMap = files.stream().map(ActivityFile::getUploaderId).distinct()
                .collect(Collectors.toMap(id -> id, this::uploaderName));
        return files.stream().map(f -> toVO(f, nameMap.getOrDefault(f.getUploaderId(), ""), creatorId)).toList();
    }

    /**
     * 查询活动下的文件实体列表，供打包下载直接使用，避免多余的对象转换。
     */
    @Override
    public List<ActivityFile> listEntitiesByActivity(Long activityId) {
        activityService.checkAccess(activityId);
        return fileMapper.selectList(new LambdaQueryWrapper<ActivityFile>()
                .eq(ActivityFile::getActivityId, activityId)
                .orderByDesc(ActivityFile::getCreateTime));
    }

    /**
     * 获取文件并校验当前用户可访问其所属活动，供下载入口复用。
     *
     * @throws BusinessException 文件不存在或无权访问活动时抛出
     */
    @Override
    public ActivityFile requireFile(Long id) {
        ActivityFile file = fileMapper.selectById(id);
        if (file == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "文件不存在");
        }
        // 下载前校验：仅活动创建人或参与成员可访问
        activityService.checkAccess(file.getActivityId());
        return file;
    }

    /**
     * 删除文件记录与磁盘文件。
     *
     * 先删物理文件再删记录：物理删除失败只告警，避免记录残留导致列表反复报错。
     *
     * @throws BusinessException 非文件上传人、非活动创建人且无文件管理权限时抛出
     */
    @Override
    public void delete(Long id) {
        ActivityFile file = requireFile(id);
        Long currentUserId = UserContext.getCurrentUserId();
        Long creatorId = creatorIdOf(file.getActivityId());
        // 权限边界：创建者与拥有 file:manage 的负责人可删任意文件，普通成员只能删自己上传的
        if (!currentUserId.equals(creatorId)
                && !UserContext.hasPermission("file:manage")
                && !currentUserId.equals(file.getUploaderId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "普通成员只能删除自己上传的文件");
        }
        try {
            Files.deleteIfExists(root().resolve(file.getStoragePath()));
        } catch (IOException e) {
            log.warn("[资料删除] 物理文件删除失败 {}", file.getStoragePath(), e);
        }
        fileMapper.deleteById(id);
        log.info("[资料删除] fileId={}, 操作人={}", id, currentUserId);
    }

    /**
     * 活动创建人 ID，用于计算文件删除权限。
     */
    private Long creatorIdOf(Long activityId) {
        Activity activity = activityService.getById(activityId);
        return activity == null ? null : activity.getCreatorId();
    }

    /**
     * 分片会话只能由发起上传的本人操作，避免拿到 uploadId 后越权续传。
     */
    private void requireSessionOwner(JSONObject meta) {
        Long uploaderId = meta.getLong("uploaderId");
        if (uploaderId != null && !uploaderId.equals(UserContext.getCurrentUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权操作该上传会话");
        }
    }

    /**
     * 文件说明去除首尾空白并限制长度，防止超长内容撑坏通知与列表排版。
     */
    private String trimDescription(String description) {
        if (description == null) {
            return null;
        }
        String value = description.trim();
        if (value.isEmpty()) {
            return null;
        }
        return value.length() > 500 ? value.substring(0, 500) : value;
    }

    /**
     * 上传后同步通知活动创建者与其他参与成员（上传人自己不重复通知）。
     *
     * 通知属于旁路逻辑，单个成员发送失败只告警，不影响上传结果。
     */
    private void notifyMembers(ActivityFile record) {
        Activity activity = activityService.getById(record.getActivityId());
        if (activity == null) {
            return;
        }
        Set<Long> targets = new HashSet<>();
        if (activity.getCreatorId() != null) {
            targets.add(activity.getCreatorId());
        }
        if (activity.getMemberIds() != null && !activity.getMemberIds().isBlank()) {
            try {
                targets.addAll(JSONUtil.toList(activity.getMemberIds(), Long.class));
            } catch (Exception e) {
                log.warn("[资料上传] 解析活动成员失败 activityId={}", activity.getId());
            }
        }
        targets.remove(record.getUploaderId());
        if (targets.isEmpty()) {
            return;
        }
        String uploader = uploaderName(record.getUploaderId());
        if (uploader.isEmpty()) {
            uploader = "参与成员";
        }
        String content = uploader + " 上传了活动文件《" + record.getName() + "》"
                + (record.getDescription() == null ? "" : "\n文件说明：" + record.getDescription())
                + "\n请前往活动详情「活动文件」查看或下载。";
        for (Long userId : targets) {
            try {
                messageService.send(userId, "活动文件上传提醒：" + activity.getTitle(), content, activity.getId(),
                        MessageType.FILE_UPLOAD);
            } catch (Exception e) {
                log.warn("[资料上传] 通知成员失败 userId={}", userId, e);
            }
        }
    }

    /* ===================== 存储与元数据 ===================== */

    /* ===================== 秒传与去重 ===================== */

    /**
     * 校验并规范化客户端上报的整文件指纹：格式不合法视为未提供，不阻断上传。
     */
    private String normalizeSha256(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toLowerCase();
        boolean hex = normalized.chars().allMatch(c -> Character.digit(c, 16) >= 0);
        return hex && normalized.length() == 64 ? normalized : null;
    }

    /**
     * 秒传判定：在同一活动范围内按“内容指纹 + 大小”查已有记录。
     *
     * 限定 activityId 而不是全局查，是因为初始化接口已经做过活动访问权限校验，
     * 这样秒传命中一定发生在用户本来就能看到该文件的范围内，不会造成越权引用。
     */
    private ActivityFile findSameFile(Long activityId, Long size, String sha256) {
        return fileMapper.selectOne(new LambdaQueryWrapper<ActivityFile>()
                .eq(ActivityFile::getActivityId, activityId)
                .eq(ActivityFile::getSize, size)
                .eq(ActivityFile::getSha256, sha256)
                .orderByAsc(ActivityFile::getId)
                .last("limit 1"));
    }

    private record StoredFile(String relativePath, long size, String sha256) {
    }

    /**
     * 落盘并计算整体 SHA-256，返回相对路径、大小与摘要。
     */
    private StoredFile store(String ext, InputStream in) throws IOException {
        Path target = finalPath(ext);
        Files.createDirectories(target.getParent());
        MessageDigest digest = sha256Digest();
        try (OutputStream out = new DigestOutputStream(Files.newOutputStream(target), digest)) {
            in.transferTo(out);
        }
        return new StoredFile(relativeOf(target).toString(), Files.size(target),
                HexFormat.of().formatHex(digest.digest()));
    }

    private Path finalPath(String ext) {
        String fileName = IdUtil.fastSimpleUUID() + (ext.isEmpty() ? "" : "." + ext);
        return root().resolve(FILE_DIR).resolve(LocalDateTime.now().format(MONTH_FORMAT)).resolve(fileName);
    }

    private Path relativeOf(Path target) {
        return root().relativize(target);
    }

    private Path root() {
        return Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    private Path chunkDir(String uploadId) {
        return root().resolve(CHUNK_DIR).resolve(uploadId);
    }

    private JSONObject readMeta(String uploadId) {
        Path meta = chunkDir(uploadId).resolve(META_FILE);
        if (!Files.exists(meta)) {
            throw new BusinessException(ResultCode.UPLOAD_SESSION_NOT_FOUND);
        }
        try {
            return JSONUtil.parseObj(Files.readString(meta, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new BusinessException(ResultCode.UPLOAD_SESSION_NOT_FOUND);
        }
    }

    private void writeMeta(String uploadId, JSONObject meta) throws IOException {
        Path dir = chunkDir(uploadId);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(META_FILE), JSONUtil.toJsonStr(meta), StandardCharsets.UTF_8);
    }

    private List<Integer> uploadedChunks(String uploadId, int totalChunks) {
        Path dir = chunkDir(uploadId);
        if (!Files.exists(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream.map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".part"))
                    .map(n -> Integer.parseInt(n.substring(0, n.length() - 5)))
                    .filter(i -> i >= 0 && i < totalChunks)
                    .sorted(Comparator.naturalOrder())
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * 合并完成后只删分片正文，保留 meta.json 以支撑重复合并的幂等判断。
     */
    private void deleteChunkParts(String uploadId) throws IOException {
        Path dir = chunkDir(uploadId);
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path part : stream.filter(p -> p.getFileName().toString().endsWith(".part")).toList()) {
                Files.deleteIfExists(part);
            }
        }
    }

    /* ===================== 工具方法 ===================== */

    private ActivityFileVO toVO(ActivityFile file, String uploaderName, Long creatorId) {
        ActivityFileVO vo = new ActivityFileVO();
        BeanUtils.copyProperties(file, vo);
        vo.setUploaderName(uploaderName);
        vo.setUrl(urlOf(file.getStoragePath()));
        Long currentUserId = UserContext.getCurrentUserId();
        vo.setCanDelete(currentUserId.equals(creatorId)
                || UserContext.hasPermission("file:manage")
                || currentUserId.equals(file.getUploaderId()));
        return vo;
    }

    /**
     * 生成带签名与过期时间的访问地址：静态映射本身不鉴权，靠签名防止地址外泄后被长期盗链。
     */
    private String urlOf(String relativePath) {
        return mediaUrlSigner.sign(relativePath);
    }

    private String uploaderName(Long uploaderId) {
        if (uploaderId == null) {
            return "";
        }
        User user = userService.getById(uploaderId);
        return user == null || user.getNickname() == null ? "" : user.getNickname();
    }

    /**
     * 去掉客户端可能带上的目录，避免路径穿越；超长文件名截断保留尾部扩展名。
     */
    private String sanitizeName(String original) {
        if (original == null || original.isBlank()) {
            return "未命名文件";
        }
        String name = original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        return name.length() > 200 ? name.substring(name.length() - 200) : name;
    }

    private String extOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase();
    }

    private void checkExtension(String ext) {
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "不支持的文件类型：" + (ext.isEmpty() ? "无扩展名" : ext));
        }
    }

    /** 读取上传文件头（最多 16 字节），用于按真实内容校验类型 */
    private byte[] headOf(MultipartFile file) {
        try (InputStream in = file.getInputStream()) {
            return in.readNBytes(16);
        } catch (IOException e) {
            throw new BusinessException(ResultCode.SERVER_ERROR, "文件读取失败，请重试");
        }
    }

    /** 读取磁盘文件头（最多 16 字节），读取失败返回空数组，交由调用方按未知类型处理 */
    private byte[] headOf(Path path) {
        try (InputStream in = Files.newInputStream(path)) {
            return in.readNBytes(16);
        } catch (IOException e) {
            log.warn("[文件校验] 读取文件头失败 {}", path, e);
            return new byte[0];
        }
    }

    private String readableSize(long bytes) {
        return bytes >= 1024 * 1024 * 1024
                ? String.format("%.0fGB", bytes / 1024.0 / 1024.0 / 1024.0)
                : String.format("%.0fMB", bytes / 1024.0 / 1024.0);
    }

    private MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺少 SHA-256 实现", e);
        }
    }

    private String sha256Hex(byte[] bytes) {
        return HexFormat.of().formatHex(sha256Digest().digest(bytes));
    }
}
