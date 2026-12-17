package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.ChatMessageDTO;
import com.aiapp.activityassistant.service.ChatService;
import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.aiapp.activityassistant.vo.FileUploadVO;
import com.aiapp.activityassistant.ws.ChatSocketHandler;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;

/**
 * Spring Web 控制器：活动群聊，历史记录与媒体上传走 REST，实时消息走 WebSocket 广播。
 *
 * 要求 {@code activity:view} 权限；仅活动发起人与参与成员可进入对应群聊。
 * 消息发送时先写入 Redis（最近消息缓存 + 待入库缓冲），由定时任务批量落库；
 * 图片与语音只落盘并返回访问地址；在线推送由 {@link ChatSocketHandler} 完成。
 */
@Tag(name = "活动群聊")
@RestController
@RequestMapping("/activities")
@RequiredArgsConstructor
@RequiresPermissions("activity:view")
public class ChatController {

    private final ChatService chatService;
    private final ChatSocketHandler chatSocketHandler;

    /**
     * 拉取活动聊天记录。
     *
     * 按时间正序返回最近若干条消息，用于进入群聊时补齐历史；数量由 {@code limit}
     * 控制，缺省 50 条，优先读取 Redis 最近消息，缓存不足时从数据库补齐。
     *
     * @param id 活动主键
     * @param limit 拉取条数
     * @return 聊天消息列表
     */
    @Operation(summary = "拉取活动聊天记录（按时间正序）")
    @GetMapping("/{id}/chat/messages")
    public Result<List<ChatMessageVO>> list(@PathVariable Long id,
            @RequestParam(defaultValue = "50") int limit) {
        return Result.success(chatService.list(id, limit));
    }

    /**
     * 发送聊天消息（文本 / 图片 / 语音）。
     *
     * 先写入 Redis 最近消息列表与待入库缓冲再广播，由定时任务批量落库；
     * 广播失败不影响发送结果。图片与语音需先调用 {@link #uploadMedia} 上传拿到地址，
     * 再把地址放入 {@code mediaUrl}。
     *
     * @param id 活动主键
     * @param dto 消息内容与类型
     * @return 已写入的消息视图对象
     */
    @Operation(summary = "发送聊天消息（文本/图片/语音，写入 Redis 后广播并异步落库）")
    @PostMapping("/{id}/chat/messages")
    public Result<ChatMessageVO> send(@PathVariable Long id, @Valid @RequestBody ChatMessageDTO dto) {
        ChatMessageVO message = chatService.send(id, dto);
        chatSocketHandler.broadcast(id, message);
        return Result.success(message);
    }

    /**
     * 上传聊天媒体（小图片或短语音）。
     *
     * 图片限 2MB、语音限 5MB；文件只落盘到 {@code /api/uploads/chat-media}，
     * 不创建数据库记录。返回的 {@code url} 即为发送消息时的 {@code mediaUrl}。
     *
     * @param id 活动主键
     * @param kind 媒体类型：image 图片 / voice 语音
     * @param file 媒体文件
     * @return 上传结果，含访问地址与文件大小
     */
    @Operation(summary = "上传聊天图片或语音（图片≤2MB，语音≤5MB，不落库）")
    @PostMapping("/{id}/chat/media")
    public Result<FileUploadVO> uploadMedia(@PathVariable Long id,
            @RequestParam("kind") String kind,
            @RequestParam("file") MultipartFile file) {
        return Result.success(chatService.uploadMedia(id, kind, file));
    }

    /**
     * 获取 WebSocket 握手票据。
     *
     * 前端先调用本接口拿到一次性票据，再用 {@code ws://host/api/ws/chat?ticket=xxx} 建立连接，
     * 避免把登录令牌放进连接 URL 被代理访问日志记录；票据 60 秒内有效且只能使用一次。
     *
     * @param id 活动主键
     * @return 仅含 {@code ticket} 一项的映射
     */
    @Operation(summary = "获取聊天 WebSocket 握手票据（一次性，60 秒有效）")
    @PostMapping("/{id}/chat/ws-ticket")
    public Result<Map<String, String>> wsTicket(@PathVariable Long id) {
        return Result.success(Map.of("ticket", chatService.createWsTicket(id)));
    }
}
