// Axios 接口封装：消息中心（我的消息、未读数、标记已读）
import { request } from './request'
import type { MessageVO } from '@/types'

/** 我的消息列表 */
export function listMyMessages() {
  return request<MessageVO[]>({ url: '/messages/mine', method: 'GET' })
}

/** 未读消息数（接口以字符串返回，展示前需转成数字） */
export function getUnreadCount() {
  return request<string>({ url: '/messages/unread-count', method: 'GET' })
}

/** 标记已读 */
export function markMessageRead(id: string) {
  return request<void>({ url: `/messages/${id}/read`, method: 'PUT' })
}

/** 全部已读 */
export function markAllMessagesRead() {
  return request<void>({ url: '/messages/read-all', method: 'PUT' })
}
