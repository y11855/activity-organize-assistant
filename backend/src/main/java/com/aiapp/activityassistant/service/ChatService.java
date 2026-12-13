package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.dto.ChatMessageDTO;
import com.aiapp.activityassistant.vo.ChatMessageVO;
import com.aiapp.activityassistant.vo.FileUploadVO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 业务接口：活动群聊领域的能力定义。
 *
 * 群聊按活动隔离，只有活动创建人与参与成员可读写；聊天记录不落数据库，
 * 最近消息保存在 Redis 列表中，媒体文件（图片/语音）只落盘、不建库记录。
 * 实时推送走长连接，接口本身只负责校验、媒体上传与历史读写。
 */
public interface ChatService {

    /**
     * 拉取活动最近的聊天记录，按时间正序。
     *
     * @param limit 返回条数上限，超过服务端阈值时会被收敛
     */
    List<ChatMessageVO> list(Long activityId, int limit);

    /**
     * 发送消息（文本 / 图片 / 语音），写入 Redis 最近消息列表。
     *
     * 写入后给其他成员补一条讨论未读提醒，同活动已有未读提醒时不重复发送。
     *
     * @return 已写入的消息视图
     */
    ChatMessageVO send(Long activityId, ChatMessageDTO dto);

    /**
     * 上传聊天媒体（小图片或短语音）。
     *
     * 只落盘到上传目录并返回可访问地址，不创建数据库记录；
     * 调用方随后把地址通过 {@link #send} 作为消息发送。
     *
     * @param kind 媒体类型：image 图片 / voice 语音
     * @param file 媒体文件
     * @return 上传结果，含访问地址与文件大小
     */
    FileUploadVO uploadMedia(Long activityId, String kind, MultipartFile file);

    /**
     * 签发 WebSocket 握手票据。
     *
     * 票据一次性、短有效期，绑定当前用户与活动，供前端建立长连接时使用，
     * 避免把登录令牌放进连接 URL 被代理日志记录。
     */
    String createWsTicket(Long activityId);
}
