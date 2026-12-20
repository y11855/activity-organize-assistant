package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.config.MediaUrlSigner;
import com.aiapp.activityassistant.dto.ChatMessageDTO;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.ChatMessage;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ChatMessageMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.aiapp.activityassistant.vo.FileUploadVO;
import com.aiapp.activityassistant.ws.ChatOfflineQueue;
import com.aiapp.activityassistant.ws.ChatWsTicketService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：群聊历史、消息发送校验、媒体上传与 WebSocket 票据。
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceImplTest {

    private static final Long CURRENT_USER_ID = 1L;
    private static final Long ACTIVITY_ID = 10L;
    private static final byte[] PNG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3};

    @TempDir
    Path tempDir;

    @Mock
    private StringRedisTemplate stringRedisTemplate;
    @Mock
    private ObjectMapper objectMapper;
    @Mock
    private ActivityService activityService;
    @Mock
    private UserService userService;
    @Mock
    private MessageService messageService;
    @Mock
    private MediaUrlSigner mediaUrlSigner;
    @Mock
    private ChatWsTicketService chatWsTicketService;
    @Mock
    private ChatOfflineQueue chatOfflineQueue;
    @Mock
    private ChatMessageMapper chatMessageMapper;
    @Mock
    private ListOperations<String, String> listOperations;

    private ChatServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ChatMessage.class);
    }

    @BeforeEach
    void setUp() {
        service = new ChatServiceImpl(stringRedisTemplate, objectMapper, activityService,
                userService, messageService, mediaUrlSigner, chatWsTicketService, chatOfflineQueue,
                chatMessageMapper);
        ReflectionTestUtils.setField(service, "uploadDir", tempDir.toString());
        UserContext.setCurrentUser(CURRENT_USER_ID, List.of("member"), List.of("chat:view"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("历史消息按时间正序返回，坏数据跳过")
    void listReturnsMessagesAndSkipsBadRows() throws Exception {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.range("activity:chat:history:10", 0, 1))
                .thenReturn(List.of("row2", "bad", "row1"));
        ChatMessageVO first = message(1L, "第一条");
        ChatMessageVO second = message(2L, "第二条");
        when(objectMapper.readValue("row2", ChatMessageVO.class)).thenReturn(second);
        when(objectMapper.readValue("row1", ChatMessageVO.class)).thenReturn(first);
        when(objectMapper.readValue("bad", ChatMessageVO.class)).thenThrow(new RuntimeException("bad json"));

        List<ChatMessageVO> list = service.list(ACTIVITY_ID, 2);

        verify(activityService).checkAccess(ACTIVITY_ID);
        assertEquals(List.of(first, second), list);
    }

    @Test
    @DisplayName("历史列表为空时返回空列表，limit 会收敛到 1-100")
    void listHandlesEmptyAndClampsLimit() {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.range("activity:chat:history:10", 0, 99)).thenReturn(null);

        assertTrue(service.list(ACTIVITY_ID, 1000).isEmpty());
        verify(activityService).checkAccess(ACTIVITY_ID);
    }

    @Test
    @DisplayName("发送文本消息会写历史并通知其他成员")
    void sendTextMessageWritesHistoryAndNotifiesMembers() throws Exception {
        stubActivityAndUser();
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(activityService.listMemberIds(ACTIVITY_ID)).thenReturn(List.of(1L, 2L, 3L));
        when(objectMapper.writeValueAsString(any(ChatMessageVO.class))).thenReturn("json");
        ChatMessageDTO dto = new ChatMessageDTO();
        dto.setType(" text ");
        dto.setContent(" 你好 ");

        ChatMessageVO result = service.send(ACTIVITY_ID, dto);

        assertNotNull(result.getId());
        assertEquals(ACTIVITY_ID, result.getActivityId());
        assertEquals(CURRENT_USER_ID, result.getSenderId());
        assertEquals("张三", result.getSenderName());
        assertEquals("text", result.getType());
        assertEquals("你好", result.getContent());
        assertNull(result.getMediaUrl());
        assertNotNull(result.getCreateTime());
        verify(listOperations).leftPush("activity:chat:history:10", "json");
        verify(listOperations).leftPush("activity:chat:pending", "json");
        verify(listOperations).trim("activity:chat:history:10", 0, 199);
        verify(stringRedisTemplate).expire("activity:chat:history:10", Duration.ofDays(7));
        verify(stringRedisTemplate).expire("activity:chat:pending", Duration.ofDays(7));
        verify(messageService).sendDiscussionNotice(2L, ACTIVITY_ID, "元旦晚会", "张三", "你好");
        verify(messageService).sendDiscussionNotice(3L, ACTIVITY_ID, "元旦晚会", "张三", "你好");
        verify(messageService, never()).sendDiscussionNotice(eq(1L), any(), any(), any(), any());
        verify(chatOfflineQueue).enqueueOffline(eq(ACTIVITY_ID), eq(List.of(1L, 2L, 3L)),
                eq(CURRENT_USER_ID), any(ChatMessageVO.class));
    }

    @Test
    @DisplayName("图片消息使用占位摘要通知其他成员")
    void sendImageMessageUsesPlaceholderSummary() throws Exception {
        stubActivityAndUser();
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(activityService.listMemberIds(ACTIVITY_ID)).thenReturn(List.of(2L));
        when(objectMapper.writeValueAsString(any(ChatMessageVO.class))).thenReturn("json");
        ChatMessageDTO dto = new ChatMessageDTO();
        dto.setType("image");
        dto.setMediaUrl(" /uploads/p.png ");

        ChatMessageVO result = service.send(ACTIVITY_ID, dto);

        assertEquals("image", result.getType());
        assertEquals("/uploads/p.png", result.getMediaUrl());
        assertNull(result.getDuration());
        verify(messageService).sendDiscussionNotice(2L, ACTIVITY_ID, "元旦晚会", "张三", "[图片]");
    }

    @Test
    @DisplayName("文本为空、媒体缺少地址、类型未知或内容超长都拒绝发送")
    void sendValidatesInput() {
        ChatMessageDTO emptyText = new ChatMessageDTO();
        emptyText.setType("text");
        BusinessException textError = assertThrows(BusinessException.class,
                () -> service.send(ACTIVITY_ID, emptyText));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), textError.getCode());

        ChatMessageDTO missingMedia = new ChatMessageDTO();
        missingMedia.setType("image");
        BusinessException mediaError = assertThrows(BusinessException.class,
                () -> service.send(ACTIVITY_ID, missingMedia));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), mediaError.getCode());

        ChatMessageDTO unknownType = new ChatMessageDTO();
        unknownType.setType("video");
        unknownType.setContent("x");
        BusinessException typeError = assertThrows(BusinessException.class,
                () -> service.send(ACTIVITY_ID, unknownType));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), typeError.getCode());

        ChatMessageDTO tooLong = new ChatMessageDTO();
        tooLong.setType("text");
        tooLong.setContent("a".repeat(501));
        BusinessException lengthError = assertThrows(BusinessException.class,
                () -> service.send(ACTIVITY_ID, tooLong));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), lengthError.getCode());
        verifyNoInteractions(userService, messageService);
    }

    @Test
    @DisplayName("历史写入失败不影响消息发送成功")
    void historyFailureDoesNotBreakSend() throws Exception {
        stubActivityAndUser();
        when(activityService.listMemberIds(ACTIVITY_ID)).thenReturn(List.of());
        when(objectMapper.writeValueAsString(any(ChatMessageVO.class)))
                .thenThrow(new RuntimeException("redis down"));
        ChatMessageDTO dto = new ChatMessageDTO();
        dto.setType("text");
        dto.setContent("hello");

        ChatMessageVO result = service.send(ACTIVITY_ID, dto);

        assertEquals("hello", result.getContent());
        verify(messageService, never()).sendDiscussionNotice(any(), any(), any(), any(), any());
        verify(listOperations, never()).leftPush(anyString(), anyString());
    }

    @Test
    @DisplayName("上传图片成功：校验文件头、落盘并返回签名地址")
    void uploadImageSavesFileAndReturnsSignedUrl() throws Exception {
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/signed");
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);

        FileUploadVO result = service.uploadMedia(ACTIVITY_ID, " image ", file);

        assertNull(result.getId());
        assertEquals("photo.png", result.getName());
        assertEquals((long) PNG.length, result.getSize());
        assertEquals("/api/uploads/signed", result.getUrl());
        ArgumentCaptor<String> pathCaptor = ArgumentCaptor.forClass(String.class);
        verify(mediaUrlSigner).sign(pathCaptor.capture());
        assertTrue(pathCaptor.getValue().startsWith("chat-media/"));
        assertTrue(pathCaptor.getValue().endsWith(".png"));
        assertTrue(Files.exists(tempDir.resolve(pathCaptor.getValue())));
    }

    @Test
    @DisplayName("上传媒体校验类型、空文件、大小上限与图片内容")
    void uploadMediaValidatesInput() {
        MockMultipartFile valid = new MockMultipartFile("file", "photo.png", "image/png", PNG);
        BusinessException kindError = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "video", valid));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), kindError.getCode());

        MockMultipartFile empty = new MockMultipartFile("file", "photo.png", "image/png", new byte[0]);
        BusinessException emptyError = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "image", empty));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), emptyError.getCode());

        MockMultipartFile badExt = new MockMultipartFile("file", "photo.exe", "image/png", PNG);
        BusinessException extError = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "image", badExt));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), extError.getCode());

        MockMultipartFile fakePng = new MockMultipartFile("file", "photo.png", "image/png",
                "not an image".getBytes());
        BusinessException signatureError = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "image", fakePng));
        assertEquals(ResultCode.PARAM_ERROR.getCode(), signatureError.getCode());
    }

    @Test
    @DisplayName("签发 WebSocket 票据会校验活动并绑定当前用户")
    void createWsTicketIssuesTicket() {
        when(chatWsTicketService.issue(CURRENT_USER_ID, ACTIVITY_ID)).thenReturn("ticket");

        assertEquals("ticket", service.createWsTicket(ACTIVITY_ID));
        verify(activityService).checkAccess(ACTIVITY_ID);
    }

    @Test
    @DisplayName("消息类型为空按文本处理，昵称缺失时显示用户名，活动不存在时跳过未读提醒")
    void sendDefaultsTypeAndHandlesMissingNicknameAndActivity() {
        User user = new User();
        user.setId(CURRENT_USER_ID);
        user.setUsername("fallback-user");
        user.setNickname(" ");
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user);
        when(activityService.getById(ACTIVITY_ID)).thenReturn(null);
        ChatMessageDTO dto = new ChatMessageDTO();
        dto.setContent("  你好  ");

        ChatMessageVO result = service.send(ACTIVITY_ID, dto);

        assertEquals("text", result.getType());
        assertEquals("fallback-user", result.getSenderName());
        assertEquals("你好", result.getContent());
        verifyNoInteractions(messageService);
    }

    @Test
    @DisplayName("未读提醒发送失败不影响消息发送结果")
    void unreadNotificationFailureIsTolerated() {
        stubActivityAndUser();
        when(activityService.listMemberIds(ACTIVITY_ID)).thenReturn(List.of(2L));
        doThrow(new RuntimeException("notify down")).when(messageService)
                .sendDiscussionNotice(2L, ACTIVITY_ID, "元旦晚会", "张三", "hi");
        ChatMessageDTO dto = new ChatMessageDTO();
        dto.setType("text");
        dto.setContent("hi");

        ChatMessageVO result = service.send(ACTIVITY_ID, dto);

        assertEquals("hi", result.getContent());
        verify(messageService).sendDiscussionNotice(2L, ACTIVITY_ID, "元旦晚会", "张三", "hi");
    }

    @Test
    @DisplayName("语音和图片超过各自大小上限时拒绝上传")
    void uploadMediaRejectsOversizeFiles() {
        MockMultipartFile largeVoice = new MockMultipartFile("file", "voice.mp3", "audio/mpeg",
                new byte[5 * 1024 * 1024 + 1]);
        BusinessException voiceError = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "voice", largeVoice));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), voiceError.getCode());
        assertTrue(voiceError.getMessage().contains("语音"));
    }

    @Test
    @DisplayName("语音扩展名非法时提示语音格式要求")
    void uploadMediaRejectsInvalidVoiceExtension() {
        MockMultipartFile file = new MockMultipartFile("file", "voice.exe", "audio/mpeg", new byte[]{1, 2, 3});
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "voice", file));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
        assertTrue(exception.getMessage().contains("语音仅支持"));
    }

    @Test
    @DisplayName("语音无需图片魔术字校验即可落盘")
    void uploadVoiceSucceeds() {
        when(mediaUrlSigner.sign(anyString())).thenReturn("/api/uploads/voice");
        MockMultipartFile file = new MockMultipartFile("file", "voice.mp3", "audio/mpeg", new byte[]{1, 2, 3});

        FileUploadVO result = service.uploadMedia(ACTIVITY_ID, "voice", file);

        assertEquals("voice.mp3", result.getName());
        assertEquals("/api/uploads/voice", result.getUrl());
    }

    @Test
    @DisplayName("读取图片文件头失败返回 SERVER_ERROR")
    void imageHeadReadFailureReturnsServerError() throws Exception {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn(10L);
        when(file.getOriginalFilename()).thenReturn("photo.png");
        when(file.getInputStream()).thenThrow(new IOException("read failed"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "image", file));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("图片落盘失败返回 SERVER_ERROR")
    void imageSaveFailureReturnsServerError() throws Exception {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn((long) PNG.length);
        when(file.getOriginalFilename()).thenReturn("photo.png");
        when(file.getInputStream())
                .thenReturn(new ByteArrayInputStream(PNG))
                .thenThrow(new IOException("save failed"));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "image", file));

        assertEquals(ResultCode.SERVER_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("语音消息保留时长并以语音占位摘要通知")
    void sendVoiceMessageUsesVoiceSummaryAndDuration() throws Exception {
        stubActivityAndUser();
        when(activityService.listMemberIds(ACTIVITY_ID)).thenReturn(List.of(2L));
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(objectMapper.writeValueAsString(any(ChatMessageVO.class))).thenReturn("json");
        ChatMessageDTO dto = new ChatMessageDTO();
        dto.setType("voice");
        dto.setMediaUrl("/uploads/voice.mp3");
        dto.setDuration(5);

        ChatMessageVO result = service.send(ACTIVITY_ID, dto);

        assertEquals("voice", result.getType());
        assertEquals(5, result.getDuration());
        verify(messageService).sendDiscussionNotice(2L, ACTIVITY_ID, "元旦晚会", "张三", "[语音]");
    }

    @Test
    @DisplayName("媒体类型或文件为空时拒绝上传")
    void uploadMediaRejectsMissingKindOrFile() {
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", PNG);
        BusinessException kindError = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, null, file));
        BusinessException fileError = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "image", null));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), kindError.getCode());
        assertEquals(ResultCode.PARAM_ERROR.getCode(), fileError.getCode());
    }

    @Test
    @DisplayName("Redis 返回空列表时历史消息为空")
    void listReturnsEmptyWhenRedisListIsEmpty() {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.range("activity:chat:history:10", 0, 9)).thenReturn(List.of());

        assertTrue(service.list(ACTIVITY_ID, 10).isEmpty());
    }

    @Test
    @DisplayName("昵称、活动标题和成员为空值时使用兜底文案")
    void sendHandlesNullNicknameTitleAndMember() throws Exception {
        User user = new User();
        user.setId(CURRENT_USER_ID);
        user.setUsername("fallback");
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user);
        Activity activity = new Activity();
        activity.setId(ACTIVITY_ID);
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity);
        when(activityService.listMemberIds(ACTIVITY_ID))
                .thenReturn(java.util.Arrays.asList((Long) null, 2L));
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(objectMapper.writeValueAsString(any(ChatMessageVO.class))).thenReturn("json");
        ChatMessageDTO dto = new ChatMessageDTO();
        dto.setType("   ");
        dto.setContent("hi");

        ChatMessageVO result = service.send(ACTIVITY_ID, dto);

        assertEquals("fallback", result.getSenderName());
        verify(messageService).sendDiscussionNotice(2L, ACTIVITY_ID, "活动", "fallback", "hi");
    }

    @Test
    @DisplayName("图片和语音消息附带的文字会进入未读摘要")
    void mediaMessageCaptionsAppearInSummary() throws Exception {
        stubActivityAndUser();
        when(activityService.listMemberIds(ACTIVITY_ID)).thenReturn(List.of(2L));
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(objectMapper.writeValueAsString(any(ChatMessageVO.class))).thenReturn("json");
        ChatMessageDTO image = new ChatMessageDTO();
        image.setType("image");
        image.setContent("现场照片");
        image.setMediaUrl("/uploads/p.png");
        ChatMessageDTO voice = new ChatMessageDTO();
        voice.setType("voice");
        voice.setContent("语音说明");
        voice.setMediaUrl("/uploads/v.mp3");

        service.send(ACTIVITY_ID, image);
        service.send(ACTIVITY_ID, voice);

        verify(messageService).sendDiscussionNotice(2L, ACTIVITY_ID, "元旦晚会", "张三", "[图片] 现场照片");
        verify(messageService).sendDiscussionNotice(2L, ACTIVITY_ID, "元旦晚会", "张三", "[语音] 语音说明");
    }

    @Test
    @DisplayName("图片超过 2MB 时提示图片大小限制")
    void uploadImageOversizeShowsImageLimit() {
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png",
                new byte[2 * 1024 * 1024 + 1]);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "image", file));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
        assertTrue(exception.getMessage().contains("图片"));
    }

    @Test
    @DisplayName("原始文件名为空时按无扩展名文件拒绝")
    void uploadMediaRejectsNullOriginalFilename() {
        MultipartFile file = mock(MultipartFile.class);
        when(file.isEmpty()).thenReturn(false);
        when(file.getSize()).thenReturn(10L);
        when(file.getOriginalFilename()).thenReturn(null);

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.uploadMedia(ACTIVITY_ID, "image", file));

        assertEquals(ResultCode.PARAM_ERROR.getCode(), exception.getCode());
    }

    @Test
    @DisplayName("Redis历史不足时从数据库补齐并按时间正序返回")
    void listFallsBackToDatabase() {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.range("activity:chat:history:10", 0, 1)).thenReturn(null);
        when(chatMessageMapper.selectList(any())).thenReturn(List.of(
                persisted(2L, "第二条", LocalDateTime.of(2026, 12, 17, 10, 1)),
                persisted(1L, "第一条", LocalDateTime.of(2026, 12, 17, 10, 0))));

        List<ChatMessageVO> list = service.list(ACTIVITY_ID, 2);

        assertEquals(2, list.size());
        assertEquals(1L, list.get(0).getId());
        assertEquals("第一条", list.get(0).getContent());
        assertEquals(2L, list.get(1).getId());
        assertEquals("第二条", list.get(1).getContent());
    }

    @Test
    @DisplayName("缓存与数据库消息按ID去重且缓存内容优先")
    void listMergesCacheAndDatabase() throws Exception {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.range("activity:chat:history:10", 0, 1)).thenReturn(List.of("row2"));
        ChatMessageVO cached = message(2L, "缓存版本");
        cached.setCreateTime(LocalDateTime.of(2026, 12, 17, 10, 1));
        when(objectMapper.readValue("row2", ChatMessageVO.class)).thenReturn(cached);
        when(chatMessageMapper.selectList(any())).thenReturn(List.of(
                persisted(2L, "数据库版本", LocalDateTime.of(2026, 12, 17, 10, 1)),
                persisted(1L, "第一条", LocalDateTime.of(2026, 12, 17, 10, 0))));

        List<ChatMessageVO> list = service.list(ACTIVITY_ID, 2);

        assertEquals(2, list.size());
        assertEquals(1L, list.get(0).getId());
        assertEquals("第一条", list.get(0).getContent());
        assertEquals(2L, list.get(1).getId());
        assertEquals("缓存版本", list.get(1).getContent());
    }

    @Test
    @DisplayName("批量落库把缓冲消息转换为实体并一次性写入")
    void flushPendingMessagesPersistsBatch() throws Exception {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.rightPop("activity:chat:pending")).thenReturn("a", "b", null);
        ChatMessageVO first = message(1L, "第一条");
        first.setActivityId(ACTIVITY_ID);
        first.setSenderId(CURRENT_USER_ID);
        first.setSenderName("张三");
        first.setType("text");
        first.setCreateTime(LocalDateTime.of(2026, 12, 17, 10, 0));
        ChatMessageVO second = message(2L, "第二条");
        second.setActivityId(ACTIVITY_ID);
        second.setSenderId(CURRENT_USER_ID);
        second.setSenderName("张三");
        second.setType("image");
        second.setMediaUrl("/uploads/p.png");
        second.setCreateTime(LocalDateTime.of(2026, 12, 17, 10, 1));
        when(objectMapper.readValue("a", ChatMessageVO.class)).thenReturn(first);
        when(objectMapper.readValue("b", ChatMessageVO.class)).thenReturn(second);
        when(chatMessageMapper.insertBatch(any())).thenReturn(2);

        int saved = service.flushPendingMessages();

        assertEquals(2, saved);
        ArgumentCaptor<List<ChatMessage>> captor = ArgumentCaptor.forClass(List.class);
        verify(chatMessageMapper).insertBatch(captor.capture());
        List<ChatMessage> entities = captor.getValue();
        assertEquals(2, entities.size());
        assertEquals(1L, entities.get(0).getId());
        assertEquals(ACTIVITY_ID, entities.get(0).getActivityId());
        assertEquals("第一条", entities.get(0).getContent());
        assertEquals(0, entities.get(0).getDeleted());
        assertEquals(LocalDateTime.of(2026, 12, 17, 10, 0), entities.get(0).getUpdateTime());
        assertEquals("/uploads/p.png", entities.get(1).getMediaUrl());
    }

    @Test
    @DisplayName("批量落库跳过无法解析的脏数据")
    void flushSkipsUnparseablePayload() throws Exception {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.rightPop("activity:chat:pending")).thenReturn("bad", (String) null);
        when(objectMapper.readValue("bad", ChatMessageVO.class)).thenThrow(new RuntimeException("bad json"));

        assertEquals(0, service.flushPendingMessages());
        verify(chatMessageMapper, never()).insertBatch(any());
    }

    @Test
    @DisplayName("批量落库失败时按原顺序回滚缓冲队列")
    void flushRequeuesWhenInsertFails() throws Exception {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.rightPop("activity:chat:pending")).thenReturn("a", "b", null);
        when(objectMapper.readValue("a", ChatMessageVO.class)).thenReturn(message(1L, "第一条"));
        when(objectMapper.readValue("b", ChatMessageVO.class)).thenReturn(message(2L, "第二条"));
        when(chatMessageMapper.insertBatch(any())).thenThrow(new RuntimeException("db down"));

        assertEquals(0, service.flushPendingMessages());
        InOrder order = inOrder(listOperations);
        order.verify(listOperations).rightPush("activity:chat:pending", "b");
        order.verify(listOperations).rightPush("activity:chat:pending", "a");
    }

    @Test
    @DisplayName("缓冲为空时不访问数据库")
    void flushDoesNothingWhenBufferEmpty() {
        when(stringRedisTemplate.opsForList()).thenReturn(listOperations);
        when(listOperations.rightPop("activity:chat:pending")).thenReturn(null);

        assertEquals(0, service.flushPendingMessages());
        verifyNoInteractions(chatMessageMapper);
    }

    private void stubActivityAndUser() {
        User user = new User();
        user.setId(CURRENT_USER_ID);
        user.setNickname("张三");
        when(userService.getById(CURRENT_USER_ID)).thenReturn(user);
        Activity activity = new Activity();
        activity.setId(ACTIVITY_ID);
        activity.setTitle("元旦晚会");
        when(activityService.getById(ACTIVITY_ID)).thenReturn(activity);
    }

    private ChatMessage persisted(Long id, String content, LocalDateTime createTime) {
        ChatMessage message = new ChatMessage();
        message.setId(id);
        message.setActivityId(ACTIVITY_ID);
        message.setSenderId(2L);
        message.setSenderName("李四");
        message.setType("text");
        message.setContent(content);
        message.setCreateTime(createTime);
        return message;
    }

    private ChatMessageVO message(Long id, String content) {
        ChatMessageVO message = new ChatMessageVO();
        message.setId(id);
        message.setContent(content);
        return message;
    }
}
