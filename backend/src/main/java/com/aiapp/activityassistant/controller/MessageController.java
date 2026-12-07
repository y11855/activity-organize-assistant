package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.service.MessageService;
import com.aiapp.activityassistant.vo.MessageVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Spring Web 控制器：站内消息接口（列表、未读数、标记已读）。
 *
 * <p>消息由任务派发、提醒触发、报名审核等业务动作自动写入，接口只提供本人消息的
 * 读取与已读标记，不提供发送入口。所有接口均隐含登录态，仅作用于当前用户的数据。</p>
 */
@Tag(name = "站内消息")
@RestController
@RequestMapping("/messages")
@RequiredArgsConstructor
public class MessageController {

    private final MessageService messageService;

    /**
     * 查询当前登录用户的站内消息列表。
     *
     * <p>按时间倒序返回，包含已读与未读，用于消息中心列表渲染。</p>
     *
     * @return 消息视图对象列表
     */
    @Operation(summary = "我的消息列表")
    @GetMapping("/mine")
    public Result<List<MessageVO>> listMine() {
        return Result.success(messageService.listMine());
    }

    /**
     * 统计当前登录用户的未读消息数。
     *
     * <p>用于前端角标轮询，只计数不返回消息内容。</p>
     *
     * @return 未读消息数量
     */
    @Operation(summary = "我的未读消息数")
    @GetMapping("/unread-count")
    public Result<Long> unreadCount() {
        return Result.success(messageService.unreadCount());
    }

    /**
     * 将指定消息标记为已读。
     *
     * <p>仅能操作属于当前用户的消息，重复标记不报错。</p>
     *
     * @param id 消息主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "标记已读")
    @PutMapping("/{id}/read")
    public Result<Void> markRead(@PathVariable Long id) {
        messageService.markRead(id);
        return Result.success();
    }

    /**
     * 将当前登录用户的全部未读消息标记为已读。
     *
     * <p>批量更新，影响范围仅限本人消息；无未读消息时同样返回成功。</p>
     *
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "全部标记已读")
    @PutMapping("/read-all")
    public Result<Void> markAllRead() {
        messageService.markAllRead();
        return Result.success();
    }
}
