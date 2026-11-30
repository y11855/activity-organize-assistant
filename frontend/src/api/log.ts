// Axios 接口封装：日志中心（概览统计、日志分页、模块筛选、行为分析、相关推荐与清空）
import { request } from './request'
import type {
  LogBehaviorVO,
  LogOverviewVO,
  LogQuery,
  LogRecommendationVO,
  PageVO,
  SysLogVO
} from '@/types'

/** 日志分页查询 */
export function pageLogs(params: LogQuery) {
  return request<PageVO<SysLogVO>>({ url: '/logs/page', method: 'GET', params })
}

/** 日志概览统计 */
export function getLogOverview() {
  return request<LogOverviewVO>({ url: '/logs/overview', method: 'GET' })
}

/** 已产生日志的业务模块（筛选项） */
export function listLogModules() {
  return request<string[]>({ url: '/logs/modules', method: 'GET' })
}

/** 行为分析：热门活动 Top10 与活跃时段分布 */
export function getLogBehavior(days = 7) {
  return request<LogBehaviorVO>({ url: '/logs/behavior', method: 'GET', params: { days } })
}

/** 相关推荐：看过指定活动的用户还看过哪些活动 */
export function getLogRecommendation(activityId: string) {
  return request<LogRecommendationVO>({
    url: '/logs/recommend',
    method: 'GET',
    params: { activityId }
  })
}

/** 清空全部日志 */
export function clearLogs() {
  return request<void>({ url: '/logs', method: 'DELETE' })
}
