package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.enums.MessageType;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.config.MediaUrlSigner;
import com.aiapp.activityassistant.dto.ChunkInitDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ActivityFile;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ActivityFileMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ActivityFileVO;
import com.aiapp.activityassistant.vo.ChunkInitVO;
import com.aiapp.activityassistant.vo.ChunkStatusVO;
import com.aiapp.activityassistant.vo.FileUploadVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：资料直传、分片续传、合并幂等、权限与下载关联。
 */
@ExtendWith(MockitoExtension.class)
class FileServiceImplTest {

    private static final Long CURRENT_USER_ID = 1L;
    private static final Long ACTIVITY_ID = 10L;
    private static final String UPLOAD_DIR = "uploads";
    private static final byte[] PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    @TempDir
    Path tempDir;

    @Mock
    private ActivityFileMapper fileMapper;
    @Mock
    private UserService userService;
    @Mock
    private ActivityService activityService;
    @Mock
    private MessageService messageService;
    @Mock
    private MediaUrlSigner mediaUrlSigner;

    private FileServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new FileServiceImpl(fileMapper, userService, activityService, messageService, mediaUrlSigner);
        ReflectionTestUtils.setField(service, "uploadDir", tempDir.toString());
        ReflectionTestUtils.setField(service, "chunkSize", 4L);
        ReflectionTestUtils.setField(service, "directMaxSize", 1024L);
        ReflectionTestUtils.setField(service, "maxFileSize", 10000L);
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ActivityFile.class);
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of("member"), List.of("file:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("直传会拒绝空文件、超直传上限、非法扩展名与伪造内容")
    void uploadRejectsInvalidFiles() {
        BusinessException nullFile = assertThrows(BusinessException.class,
                () -> service.upload(ACTIVITY_ID, null, null, null));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), nullFile.getCode());

        MockMultipartFile empty = new MockMultipartFile("file", "empty.png", "image/png", new byte[0]);
        BusinessException emptyError = assertThrows(BusinessException.class,
                () -> service.upload(ACTIVITY_ID, null, null, empty));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), emptyError.getCode());

        ReflectionTestUtils.setField(service, "directMaxSize", 4L);
        MockMultipartFile large = new MockMultipartFile("file", "photo.png", "image/png", PNG);
        BusinessException sizeError = assertThrows(BusinessException.class,
                () -> service.upload(ACTIVITY_ID, null, null, large));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), sizeError.getCode());

        ReflectionTestUtils.setField(service, "directMaxSize", 1024L);
        MockMultipartFile badExt = new MockMultipartFile("file", "run.exe", "application/octet-stream", PNG);
        BusinessException extError = assertThrows(BusinessException.class,
                () -> service.upload(ACTIVITY_ID, null, null, badExt));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), extError.getCode());

        MockMultipartFile fake = new MockMultipartFile("file", "fake.png", "image/png",
                "hello".getBytes(StandardCharsets.UTF_8));
        BusinessException signatureError = assertThrows(BusinessException.class,
                () -> service.upload(ACTIVITY_ID, null, null, fake));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), signatureError.getCode());
        verifyNoInteractions(fileMapper, messageService);
    }

    @Test
    @DisplayName("带活动的直传会建记录、落盘并通知其他成员")
    void uploadStoresFileAndNotifiesMembers() throws Exception {
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity(2L, "[2,3]", "元旦晚会"));
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user(CURRENT_USER_ID, "李四"));
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        doAnswer(invocation -> {
            ActivityFile record = invocation.getArgument(0);
            record.setId(7L);
            return 1;
        }).when(fileMapper).insert(any(ActivityFile.class));
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        FileUploadVO result = service.upload(ACTIVITY_ID, " 展示图 ", "  说明  ", file);

        assertEquals(7L, result.getId());
        assertEquals("展示图", result.getName());
        assertEquals((long) PNG.length, result.getSize());
        assertEquals("/api/uploads/signed", result.getUrl());
        ArgumentCaptor<ActivityFile> captor = ArgumentCaptor.forClass(ActivityFile.class);
        verify(fileMapper).insert(captor.capture());
        ActivityFile saved = captor.getValue();
        assertEquals(ACTIVITY_ID, saved.getActivityId());
        assertEquals(CURRENT_USER_ID, saved.getUploaderId());
        assertEquals("png", saved.getExt());
        assertEquals("说明", saved.getDescription());
        assertEquals((long) PNG.length, saved.getSize());
        assertNotNull(saved.getSha256());
        assertTrue(saved.getStoragePath().replace('\\', '/').startsWith("activity-files/"));
        assertTrue(Files.exists(tempDir.resolve(saved.getStoragePath())));
        verify(activityService).checkAccess(ACTIVITY_ID);
        verify(messageService).send(eq(2L), eq("活动文件上传提醒：元旦晚会"),
                contains("李四 上传了活动文件《展示图》"), eq(ACTIVITY_ID), eq(MessageType.FILE_UPLOAD));
        verify(messageService).send(eq(3L), eq("活动文件上传提醒：元旦晚会"),
                contains("李四 上传了活动文件《展示图》"), eq(ACTIVITY_ID), eq(MessageType.FILE_UPLOAD));
    }

    @Test
    @DisplayName("无活动的直传只落盘，不建记录也不通知")
    void uploadWithoutActivitySkipsRecord() {
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        FileUploadVO result = service.upload(null, null, null, file);

        assertNull(result.getId());
        assertEquals("photo.png", result.getName());
        verify(mediaUrlSigner).sign(anyString());
        verifyNoInteractions(fileMapper, messageService, activityService);
    }

    @Test
    @DisplayName("初始化分片会话后可以查询进度")
    void initChunkCreatesSession() {
        ChunkInitDTO dto = chunkDto(11L, "data.png");

        ChunkInitVO init = service.initChunk(dto);

        assertEquals(4L, init.getChunkSize());
        assertEquals(3, init.getTotalChunks());
        assertNotNull(init.getUploadId());
        verify(activityService).checkAccess(ACTIVITY_ID);

        ChunkStatusVO status = service.chunkStatus(init.getUploadId());
        assertEquals(init.getUploadId(), status.getUploadId());
        assertEquals("data.png", status.getFileName());
        assertEquals(11L, status.getFileSize());
        assertEquals(4L, status.getChunkSize());
        assertEquals(3, status.getTotalChunks());
        assertTrue(status.getUploadedChunks().isEmpty());
        assertFalse(status.isMerged());
    }

    @Test
    @DisplayName("分片上传校验会话归属、序号、大小与 SHA-256")
    void uploadChunkValidatesInput() throws Exception {
        ChunkInitVO init = service.initChunk(chunkDto(11L, "data.png"));
        String uploadId = init.getUploadId();
        byte[] part0 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
        byte[] part1 = new byte[]{0x0D, 0x0A, 0x1A, 0x0A};
        MockMultipartFile chunk0 = chunk(part0);
        MockMultipartFile chunk1 = chunk(part1);

        UserContext.setCurrentUser(2L, List.of(), List.of());
        BusinessException ownerError = assertThrows(BusinessException.class,
                () -> service.uploadChunk(uploadId, 0, sha256(part0), chunk0));
        assertEquals(ResultCode.FORBIDDEN.getCode(), ownerError.getCode());
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of(), List.of());

        BusinessException indexError = assertThrows(BusinessException.class,
                () -> service.uploadChunk(uploadId, -1, sha256(part0), chunk0));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), indexError.getCode());

        BusinessException outOfRange = assertThrows(BusinessException.class,
                () -> service.uploadChunk(uploadId, 3, sha256(part0), chunk0));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), outOfRange.getCode());

        MockMultipartFile empty = new MockMultipartFile("chunk", "chunk", null, new byte[0]);
        BusinessException emptyError = assertThrows(BusinessException.class,
                () -> service.uploadChunk(uploadId, 0, sha256(part0), empty));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), emptyError.getCode());

        MockMultipartFile shortChunk = chunk(new byte[]{1, 2, 3});
        BusinessException sizeError = assertThrows(BusinessException.class,
                () -> service.uploadChunk(uploadId, 0, sha256(part0), shortChunk));
        assertEquals(ResultCode.CHUNK_CHECKSUM_MISMATCH.getCode(), sizeError.getCode());

        BusinessException hashError = assertThrows(BusinessException.class,
                () -> service.uploadChunk(uploadId, 0, "bad-sha", chunk0));
        assertEquals(ResultCode.CHUNK_CHECKSUM_MISMATCH.getCode(), hashError.getCode());
    }

    @Test
    @DisplayName("合并要求分片齐全，成功后写入记录、清理分片并支持重复合并")
    void mergeRequiresAllChunksAndIsIdempotent() throws Exception {
        ChunkInitVO init = service.initChunk(chunkDto(11L, "data.png"));
        String uploadId = init.getUploadId();
        BusinessException missingError = assertThrows(BusinessException.class,
                () -> service.merge(uploadId));
        assertEquals(ResultCode.CHUNK_NOT_COMPLETE.getCode(), missingError.getCode());

        byte[] content = PNG;
        byte[] part0 = java.util.Arrays.copyOfRange(content, 0, 4);
        byte[] part1 = java.util.Arrays.copyOfRange(content, 4, 8);
        byte[] part2 = java.util.Arrays.copyOfRange(content, 8, 11);
        service.uploadChunk(uploadId, 0, sha256(part0), chunk(part0));
        service.uploadChunk(uploadId, 1, sha256(part1), chunk(part1));
        service.uploadChunk(uploadId, 2, sha256(part2), chunk(part2));

        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity(CURRENT_USER_ID, "[1]", "元旦晚会"));
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user(CURRENT_USER_ID, "张三"));
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        doAnswer(invocation -> {
            ActivityFile record = invocation.getArgument(0);
            record.setId(50L);
            return 1;
        }).when(fileMapper).insert(any(ActivityFile.class));

        ActivityFileVO first = service.merge(uploadId);

        assertEquals(50L, first.getId());
        assertEquals("data.png", first.getName());
        assertEquals("/api/uploads/signed", first.getUrl());
        ArgumentCaptor<ActivityFile> captor = ArgumentCaptor.forClass(ActivityFile.class);
        verify(fileMapper).insert(captor.capture());
        ActivityFile saved = captor.getValue();
        assertEquals((long) content.length, saved.getSize());
        assertEquals(sha256(content), saved.getSha256());
        assertArrayEquals(content, Files.readAllBytes(tempDir.resolve(saved.getStoragePath())));

        ChunkStatusVO status = service.chunkStatus(uploadId);
        assertTrue(status.getUploadedChunks().isEmpty());
        assertTrue(status.isMerged());

        when(fileMapper.selectById(50L)).thenReturn(saved);
        ActivityFileVO second = service.merge(uploadId);

        assertEquals(50L, second.getId());
        verify(fileMapper, times(1)).insert(any(ActivityFile.class));
    }

    @Test
    @DisplayName("合并不存在的会话抛 UPLOAD_SESSION_NOT_FOUND")
    void mergeMissingSession() {
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.merge("not-exists"));
        assertEquals(ResultCode.UPLOAD_SESSION_NOT_FOUND.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("文件列表回填上传人姓名与删除权限")
    void listByActivityMapsUploaderAndCanDelete() {
        ActivityFile mine = activityFile(1L, CURRENT_USER_ID, "mine.txt");
        ActivityFile other = activityFile(2L, 3L, "other.txt");
        when(fileMapper.selectList(any())).thenReturn(List.of(mine, other));
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity(2L, null, "元旦晚会"));
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user(CURRENT_USER_ID, "张三"));
        when(userService.getById(3L)).thenReturn(user(3L, "王五"));
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");

        List<ActivityFileVO> list = service.listByActivity(ACTIVITY_ID);

        assertEquals(2, list.size());
        assertEquals("张三", list.get(0).getUploaderName());
        assertTrue(list.get(0).getCanDelete());
        assertEquals("王五", list.get(1).getUploaderName());
        assertFalse(list.get(1).getCanDelete());
        verify(activityService, times(2)).checkAccess(ACTIVITY_ID);
    }

    @Test
    @DisplayName("删除文件：普通成员只能删自己上传的，有 file:manage 可删任意文件")
    void deleteEnforcesPermission() throws Exception {
        Path path = tempDir.resolve("activity-files/202612/x.txt");
        Files.createDirectories(path.getParent());
        Files.writeString(path, "content", StandardCharsets.UTF_8);
        ActivityFile file = activityFile(5L, 3L, "x.txt");
        file.setActivityId(ACTIVITY_ID);
        when(fileMapper.selectById(5L)).thenReturn(file);
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity(2L, null, "元旦晚会"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.delete(5L));
        assertEquals(ResultCode.FORBIDDEN.getCode(), exception.getCode());
        assertTrue(Files.exists(path));
        verify(fileMapper, never()).deleteById(5L);

        UserContext.setCurrentUser(CURRENT_USER_ID, List.of(), List.of("file:manage"));
        service.delete(5L);

        assertFalse(Files.exists(path));
        verify(fileMapper).deleteById(5L);
        verify(activityService, times(2)).checkAccess(ACTIVITY_ID);
    }

    @Test
    @DisplayName("获取文件时不存在返回 NOT_FOUND")
    void requireFileMissing() {
        when(fileMapper.selectById(99L)).thenReturn(null);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.requireFile(99L));
        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("初始化分片会话拒绝非法扩展名和超过上限的文件")
    void initChunkRejectsInvalidExtensionAndOversizeFile() {
        BusinessException ext = assertThrows(BusinessException.class,
                () -> service.initChunk(chunkDto(11L, "bad.exe")));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), ext.getCode());
        BusinessException size = assertThrows(BusinessException.class,
                () -> service.initChunk(chunkDto(10001L, "data.png")));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), size.getCode());
        verify(activityService, times(2)).checkAccess(ACTIVITY_ID);
    }

    @Test
    @DisplayName("读取分片失败返回 SERVER_ERROR")
    void uploadChunkReadFailureReturnsServerError() throws Exception {
        ChunkInitVO init = service.initChunk(chunkDto(11L, "data.png"));
        byte[] part0 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};
        MultipartFile chunk = org.mockito.Mockito.mock(MultipartFile.class);
        when(chunk.isEmpty()).thenReturn(false);
        when(chunk.getBytes()).thenThrow(new IOException("read failed"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.uploadChunk(init.getUploadId(), 0, sha256(part0), chunk));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("合并时发现伪造文件头会删除目标文件并拒绝建记录")
    void mergeRejectsSpoofedFileSignature() throws Exception {
        ChunkInitVO init = service.initChunk(chunkDto(11L, "data.png"));
        String uploadId = init.getUploadId();
        byte[] fake = "hello world".getBytes(StandardCharsets.UTF_8);
        byte[] part0 = java.util.Arrays.copyOfRange(fake, 0, 4);
        byte[] part1 = java.util.Arrays.copyOfRange(fake, 4, 8);
        byte[] part2 = java.util.Arrays.copyOfRange(fake, 8, 11);
        service.uploadChunk(uploadId, 0, sha256(part0), chunk(part0));
        service.uploadChunk(uploadId, 1, sha256(part1), chunk(part1));
        service.uploadChunk(uploadId, 2, sha256(part2), chunk(part2));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.merge(uploadId));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
        verify(fileMapper, never()).insert(any(ActivityFile.class));
    }

    @Test
    @DisplayName("上传人本人可以删除自己上传的文件")
    void uploaderCanDeleteOwnFile() {
        ActivityFile file = activityFile(5L, CURRENT_USER_ID, "mine.txt");
        when(fileMapper.selectById(5L)).thenReturn(file);
        when(activityService.getById(ACTIVITY_ID)).thenReturn(null);

        service.delete(5L);

        verify(fileMapper).deleteById(5L);
    }

    @Test
    @DisplayName("上传时活动不存在则只落盘不发送成员通知")
    void uploadWithMissingActivitySkipsNotify() {
        when(activityService.getById(ACTIVITY_ID)).thenReturn(null);
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        service.upload(ACTIVITY_ID, null, null, file);

        verify(fileMapper).insert(any(ActivityFile.class));
        verifyNoInteractions(messageService);
    }

    @Test
    @DisplayName("读取上传文件头失败返回 SERVER_ERROR")
    void uploadHeadReadFailureReturnsServerError() throws Exception {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn((long) PNG.length);
        when(file.getOriginalFilename()).thenReturn("photo.png");
        when(file.getInputStream()).thenThrow(new IOException("read failed"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.upload(ACTIVITY_ID, null, null, file));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("保存文件时读取上传流失败返回 SERVER_ERROR")
    void uploadStoreReadFailureReturnsServerError() throws Exception {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn((long) PNG.length);
        when(file.getOriginalFilename()).thenReturn("photo.png");
        when(file.getInputStream())
                .thenReturn(new ByteArrayInputStream(PNG))
                .thenThrow(new IOException("read failed"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.upload(ACTIVITY_ID, null, null, file));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("上传目录不可创建时初始化分片返回 SERVER_ERROR")
    void initChunkStorageFailureReturnsServerError() throws Exception {
        Path blocker = tempDir.resolve("not-a-directory");
        Files.writeString(blocker, "blocked", StandardCharsets.UTF_8);
        ReflectionTestUtils.setField(service, "uploadDir", blocker.toString());

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.initChunk(chunkDto(11L, "data.png")));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("分片目标不可写时上传分片返回 SERVER_ERROR")
    void uploadChunkWriteFailureReturnsServerError() throws Exception {
        ChunkInitVO init = service.initChunk(chunkDto(11L, "data.png"));
        Path partPath = tempDir.resolve("chunks").resolve(init.getUploadId()).resolve("0.part");
        Files.createDirectories(partPath);
        byte[] part0 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.uploadChunk(init.getUploadId(), 0, sha256(part0), chunk(part0)));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("合并目标目录不可创建时返回 SERVER_ERROR")
    void mergeStorageFailureReturnsServerError() throws Exception {
        ChunkInitVO init = service.initChunk(chunkDto(11L, "data.png"));
        String uploadId = init.getUploadId();
        service.uploadChunk(uploadId, 0, sha256(java.util.Arrays.copyOfRange(PNG, 0, 4)),
                chunk(java.util.Arrays.copyOfRange(PNG, 0, 4)));
        service.uploadChunk(uploadId, 1, sha256(java.util.Arrays.copyOfRange(PNG, 4, 8)),
                chunk(java.util.Arrays.copyOfRange(PNG, 4, 8)));
        service.uploadChunk(uploadId, 2, sha256(java.util.Arrays.copyOfRange(PNG, 8, 11)),
                chunk(java.util.Arrays.copyOfRange(PNG, 8, 11)));
        Files.writeString(tempDir.resolve("activity-files"), "blocked", StandardCharsets.UTF_8);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.merge(uploadId));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("活动成员 JSON 损坏时上传仍成功，只通知创建人")
    void uploadToleratesMalformedMemberJson() {
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity(2L, "not-json", "元旦晚会"));
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user(CURRENT_USER_ID, "李四"));
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        service.upload(ACTIVITY_ID, null, null, file);

        verify(messageService).send(eq(2L), eq("活动文件上传提醒：元旦晚会"),
                contains("李四 上传了活动文件"), eq(ACTIVITY_ID), eq(MessageType.FILE_UPLOAD));
    }

    @Test
    @DisplayName("上传人姓名缺失时通知使用参与成员占位")
    void uploadNotificationFallsBackToAnonymousUploader() {
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity(2L, null, "元旦晚会"));
        when(userService.getById(CURRENT_USER_ID)).thenReturn(null);
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        service.upload(ACTIVITY_ID, null, null, file);

        verify(messageService).send(eq(2L), eq("活动文件上传提醒：元旦晚会"),
                contains("参与成员 上传了活动文件"), eq(ACTIVITY_ID), eq(MessageType.FILE_UPLOAD));
    }

    @Test
    @DisplayName("通知发送失败只告警，不影响文件上传")
    void uploadNotificationFailureIsTolerated() {
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity(2L, null, "元旦晚会"));
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user(CURRENT_USER_ID, "张三"));
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        doThrow(new RuntimeException("message down")).when(messageService)
                .send(eq(2L), anyString(), anyString(), eq(ACTIVITY_ID), eq(MessageType.FILE_UPLOAD));
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        FileUploadVO result = service.upload(ACTIVITY_ID, null, null, file);

        assertEquals("photo.png", result.getName());
        verify(messageService).send(eq(2L), anyString(), anyString(), eq(ACTIVITY_ID),
                eq(MessageType.FILE_UPLOAD));
    }

    @Test
    @DisplayName("活动下没有文件时列表返回空集合")
    void listByActivityReturnsEmptyWhenNoFiles() {
        when(fileMapper.selectList(any())).thenReturn(List.of());

        assertTrue(service.listByActivity(ACTIVITY_ID).isEmpty());
        verify(activityService, times(2)).checkAccess(ACTIVITY_ID);
    }

    @Test
    @DisplayName("物理文件删除失败仍然删除数据库记录")
    void deleteToleratesPhysicalDeleteFailure() throws Exception {
        Path path = tempDir.resolve("activity-files/202612/folder");
        Files.createDirectories(path);
        Files.writeString(path.resolve("child.txt"), "child", StandardCharsets.UTF_8);
        ActivityFile file = activityFile(5L, CURRENT_USER_ID, "folder");
        file.setStoragePath("activity-files/202612/folder");
        when(fileMapper.selectById(5L)).thenReturn(file);
        when(activityService.getById(ACTIVITY_ID)).thenReturn(null);

        service.delete(5L);

        verify(fileMapper).deleteById(5L);
    }

    @Test
    @DisplayName("空白文件说明保存为 null")
    void uploadTrimsDescriptionToNull() {
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        when(activityService.getById(ACTIVITY_ID)).thenReturn(null);
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        service.upload(ACTIVITY_ID, null, "   ", file);

        ArgumentCaptor<ActivityFile> captor = ArgumentCaptor.forClass(ActivityFile.class);
        verify(fileMapper).insert(captor.capture());
        assertNull(captor.getValue().getDescription());
    }

    @Test
    @DisplayName("会话元数据读取失败返回 UPLOAD_SESSION_NOT_FOUND")
    void chunkStatusToleratesUnreadableMeta() throws Exception {
        ChunkInitVO init = service.initChunk(chunkDto(11L, "data.png"));
        Path meta = tempDir.resolve("chunks").resolve(init.getUploadId()).resolve("meta.json");
        Files.delete(meta);
        Files.createDirectories(meta);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.chunkStatus(init.getUploadId()));

        assertEquals(ResultCode.UPLOAD_SESSION_NOT_FOUND.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("分片目录不存在或残留分片不存在时安全返回")
    void missingChunkDirectoryAndCleanupAreSafe() {
        assertTrue(((List<?>) ReflectionTestUtils.invokeMethod(
                service, "uploadedChunks", "missing", 3)).isEmpty());
        ReflectionTestUtils.invokeMethod(service, "deleteChunkParts", "missing");
    }

    @Test
    @DisplayName("上传人为空时列表仍能映射")
    void listByActivityHandlesNullUploader() {
        ActivityFile file = activityFile(1L, null, "null.txt");
        when(fileMapper.selectList(any())).thenReturn(List.of(file));
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity(2L, null, "元旦晚会"));
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");

        List<ActivityFileVO> files = service.listByActivity(ACTIVITY_ID);

        assertEquals("", files.get(0).getUploaderName());
        assertFalse(files.get(0).getCanDelete());
    }

    @Test
    @DisplayName("原始文件名为空时拒绝无扩展名文件")
    void uploadRejectsMissingOriginalFilename() {
        MockMultipartFile file = new MockMultipartFile("file", null, "image/png", PNG);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.upload(ACTIVITY_ID, null, null, file));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("磁盘文件头读取失败返回空数组，大小展示支持 GB")
    void helperFallbacksForUnreadableHeadAndGigabyteSize() throws Exception {
        Path directory = tempDir.resolve("a-directory");
        Files.createDirectories(directory);

        byte[] head = ReflectionTestUtils.invokeMethod(service, "headOf", directory);
        assertEquals(0, head.length);
        assertEquals("1GB", ReflectionTestUtils.invokeMethod(service, "readableSize", 1024L * 1024 * 1024));
    }

    @Test
    @DisplayName("超长文件说明会截断到 500 字")
    void uploadTruncatesLongDescription() {
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        when(activityService.getById(ACTIVITY_ID)).thenReturn(null);
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        service.upload(ACTIVITY_ID, null, "描".repeat(600), file);

        ArgumentCaptor<ActivityFile> captor = ArgumentCaptor.forClass(ActivityFile.class);
        verify(fileMapper).insert(captor.capture());
        assertEquals(500, captor.getValue().getDescription().length());
    }

    @Test
    @DisplayName("自定义名称为空白时沿用原始文件名")
    void uploadUsesOriginalNameWhenDisplayNameBlank() {
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        when(activityService.getById(ACTIVITY_ID)).thenReturn(null);
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        service.upload(ACTIVITY_ID, "   ", null, file);

        ArgumentCaptor<ActivityFile> captor = ArgumentCaptor.forClass(ActivityFile.class);
        verify(fileMapper).insert(captor.capture());
        assertEquals("photo.png", captor.getValue().getName());
    }

    @Test
    @DisplayName("超长原始文件名只保留尾部 200 个字符")
    void uploadSanitizesVeryLongFileName() {
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        when(activityService.getById(ACTIVITY_ID)).thenReturn(null);
        String longName = "a".repeat(240) + ".png";
        MockMultipartFile file = new MockMultipartFile("file", longName, "image/png", PNG);

        service.upload(ACTIVITY_ID, null, null, file);

        ArgumentCaptor<ActivityFile> captor = ArgumentCaptor.forClass(ActivityFile.class);
        verify(fileMapper).insert(captor.capture());
        assertEquals(200, captor.getValue().getName().length());
        assertTrue(captor.getValue().getName().endsWith(".png"));
    }

    @Test
    @DisplayName("上传分片缺文件或缺少校验值都被拒绝")
    void uploadChunkRejectsNullFileAndNullSha() throws Exception {
        ChunkInitVO init = service.initChunk(chunkDto(11L, "data.png"));
        byte[] part0 = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47};

        BusinessException nullFile = assertThrows(BusinessException.class,
                () -> service.uploadChunk(init.getUploadId(), 0, sha256(part0), null));
        BusinessException nullSha = assertThrows(BusinessException.class,
                () -> service.uploadChunk(init.getUploadId(), 0, null, chunk(part0)));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), nullFile.getCode());
        assertEquals(ResultCode.CHUNK_CHECKSUM_MISMATCH.getCode(), nullSha.getCode());
    }

    private ChunkInitDTO chunkDto(Long size, String name) {
        ChunkInitDTO dto = new ChunkInitDTO();
        dto.setActivityId(ACTIVITY_ID);
        dto.setFileName(name);
        dto.setFileSize(size);
        return dto;
    }

    private MockMultipartFile chunk(byte[] bytes) {
        return new MockMultipartFile("chunk", "chunk", null, bytes);
    }

    private Activity activity(Long creatorId, String memberIds, String title) {
        Activity activity = new Activity();
        activity.setId(ACTIVITY_ID);
        activity.setCreatorId(creatorId);
        activity.setMemberIds(memberIds);
        activity.setTitle(title);
        return activity;
    }

    private User user(Long id, String nickname) {
        User user = new User();
        user.setId(id);
        user.setNickname(nickname);
        return user;
    }

    private ActivityFile activityFile(Long id, Long uploaderId, String name) {
        ActivityFile file = new ActivityFile();
        file.setId(id);
        file.setActivityId(ACTIVITY_ID);
        file.setUploaderId(uploaderId);
        file.setName(name);
        file.setStoragePath("activity-files/202612/" + name);
        return file;
    }

    private String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
}
