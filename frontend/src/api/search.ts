// Axios 接口封装：全局搜索
import { request } from './request'
import type { GlobalSearchVO } from '@/types'

/** 全局搜索参数：type 为 all 时按模块分组返回预览，指定模块时分页返回 */
export interface GlobalSearchParams {
  keyword: string
  /** all / activity / questionnaire / task / reminder */
  type?: string
  page?: number
  size?: number
}

/** 跨模块全局全文搜索（活动/报名问卷/任务分工/定时提醒） */
export function globalSearch(params: GlobalSearchParams) {
  return request<GlobalSearchVO>({ url: '/search', method: 'GET', params })
}
