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
