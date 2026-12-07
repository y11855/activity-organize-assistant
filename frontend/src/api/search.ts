// Axios 接口封装：全局搜索
import { request } from './request'
import type { GlobalSearchVO } from '@/types'

/** 跨模块全局搜索（活动/报名问卷/任务分工/定时提醒） */
export function globalSearch(params: { keyword: string; limit?: number }) {
  return request<GlobalSearchVO>({ url: '/search', method: 'GET', params })
}
