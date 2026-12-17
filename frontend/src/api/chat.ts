// Axios 接口封装：活动群聊消息的拉取、发送与聊天媒体上传
import { request } from './request'
import type { ChatMessageType, ChatMessageVO, FileUploadVO } from '@/types'

/** 发送聊天消息的请求体：文本消息传 content，图片/语音消息传 mediaUrl（可附带 content 作说明） */
export interface SendChatMessagePayload {
  /** 消息类型，缺省 text */
  type?: ChatMessageType
  /** 文本内容；图片/语音可留空 */
  content?: string
  /** 图片或语音的访问地址 */
  mediaUrl?: string
  /** 语音时长（秒） */
  duration?: number
}

/** 拉取活动聊天记录（按时间正序，优先读 Redis 缓存，不足时由后端从数据库补齐） */
export function listChatMessages(activityId: string, limit = 50) {
  return request<ChatMessageVO[]>({
    url: `/activities/${activityId}/chat/messages`,
    method: 'GET',
    params: { limit }
  })
}

/** 发送聊天消息（后端先写 Redis 并广播，随后由定时任务批量落库） */
export function sendChatMessage(activityId: string, payload: SendChatMessagePayload) {
  return request<ChatMessageVO>({
    url: `/activities/${activityId}/chat/messages`,
    method: 'POST',
    data: payload
  })
}

/**
 * 获取 WebSocket 握手票据（一次性，60 秒有效）。
 * 连接 URL 只携带票据，不再携带可直接复用的登录令牌。
 */
export function createChatWsTicket(activityId: string) {
  return request<{ ticket: string }>({
    url: `/activities/${activityId}/chat/ws-ticket`,
    method: 'POST'
  }).then((res) => res.ticket)
}

/**
 * 上传聊天媒体（小图片或短语音）。
 * 只落盘并返回访问地址，不创建数据库记录；返回的 url 用于发送消息时的 mediaUrl。
 */
export function uploadChatMedia(
  activityId: string,
  kind: 'image' | 'voice',
  file: Blob,
  fileName: string
) {
  const formData = new FormData()
  formData.append('file', file, fileName)
  return request<FileUploadVO>({
    url: `/activities/${activityId}/chat/media`,
    method: 'POST',
    params: { kind },
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}
