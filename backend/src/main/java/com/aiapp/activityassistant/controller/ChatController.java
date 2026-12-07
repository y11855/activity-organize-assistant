package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.ChatMessageDTO;
import com.aiapp.activityassistant.service.ChatService;
import com.aiapp.activityassistant.vo.ChatMessageVO;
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

import java.util.List;

/**
 * Spring Web 控制器：活动群聊，历史记录走 REST，实时消息走 WebSocket 广播。
 *
 * <p>要求 {@code activity:view} 权限；仅活动发起人与参与成员可进入对应群聊。
 * REST 接口只负责消息持久化与历史拉取，在线推送由 {@link ChatSocketHandler} 完成，
 * 未在线的成员下次拉取历史时补齐。</p>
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
     * <p>按时间正序返回最近若干条消息，用于进入群聊时补齐历史；数量由 {@code limit}
     * 控制，缺省 50 条。</p>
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
     * 发送聊天消息。
     *
     * <p>先落库再广播：内容去除首尾空白后持久化，随后推送给该活动当前在线的所有会话，
     * 广播失败不影响落库结果；消息是活动群聊的共享数据，不额外做发送者身份校验。</p>
     *
     * @param id 活动主键
     * @param dto 消息内容
     * @return 已持久化的消息视图对象
     */
    @Operation(summary = "发送聊天消息（保存后通过 WebSocket 广播给在线成员）")
    @PostMapping("/{id}/chat/messages")
    public Result<ChatMessageVO> send(@PathVariable Long id, @Valid @RequestBody ChatMessageDTO dto) {
        ChatMessageVO message = chatService.send(id, dto.getContent().trim());
        chatSocketHandler.broadcast(id, message);
        return Result.success(message);
    }
}
