// Axios 接口封装：报名问卷、答题提交、报名统计与导出
import { request } from './request'
import type {
  QuestionnaireVO,
  QuestionnaireResponseVO,
  ResponseStatisticsVO,
  PageQuery,
  PageVO
} from '@/types'

/** 发布问卷 */
export function publishQuestionnaire(id: string) {
  return request<void>({ url: `/questionnaires/${id}/publish`, method: 'PUT' })
}

/** 截止问卷 */
export function closeQuestionnaire(id: string) {
  return request<void>({ url: `/questionnaires/${id}/close`, method: 'PUT' })
}

/** 活动问卷列表 */
export function listQuestionnaires(activityId: string) {
  return request<QuestionnaireVO[]>({ url: `/questionnaires?activityId=${activityId}`, method: 'GET' })
}

/** 分页获取我的问卷列表（含封面、报名数），type: 1报名问卷 2反馈问卷 */
export function listMyQuestionnaires(params: PageQuery & { type?: number } = {}) {
  return request<PageVO<QuestionnaireVO>>({ url: '/questionnaires/mine', method: 'GET', params })
}

/** 分页获取全部已发布问卷（所有登录用户可看可填） */
export function listPublishedQuestionnaires(params: PageQuery = {}) {
  return request<PageVO<QuestionnaireVO>>({ url: '/questionnaires/published', method: 'GET', params })
}

/** 分页获取我填写过的问卷，type: 1报名问卷 2反馈问卷 */
export function listRegisteredQuestionnaires(params: PageQuery & { type?: number } = {}) {
  return request<PageVO<QuestionnaireVO>>({ url: '/questionnaires/registered', method: 'GET', params })
}

/** 分页获取我点赞过的问卷 */
export function listLikedQuestionnaires(params: PageQuery = {}) {
  return request<PageVO<QuestionnaireVO>>({ url: '/questionnaires/liked', method: 'GET', params })
}

/** 分页获取为我推荐的活动问卷 */
export function listRecommendedQuestionnaires(params: PageQuery = {}) {
  return request<PageVO<QuestionnaireVO>>({ url: '/questionnaires/recommended', method: 'GET', params })
}

/** 点赞问卷 */
export function likeQuestionnaire(id: string) {
  return request<void>({ url: `/questionnaires/${id}/like`, method: 'POST' })
}

/** 取消点赞 */
export function unlikeQuestionnaire(id: string) {
  return request<void>({ url: `/questionnaires/${id}/like`, method: 'DELETE' })
}

/** 问卷详情（填写页） */
export function getQuestionnaireById(id: string) {
  return request<QuestionnaireVO>({ url: `/questionnaires/${id}`, method: 'GET' })
}

/** 编辑问卷（含封面） */
export function updateQuestionnaire(
  id: string,
  payload: { title: string; description?: string; coverImage?: string; questions?: string }
) {
  return request<void>({ url: `/questionnaires/${id}`, method: 'PUT', data: payload })
}

/** 提交答卷 */
export function submitResponse(id: string, answer: string) {
  return request<void>({ url: `/questionnaires/${id}/responses`, method: 'POST', data: { answer } })
}

/** 查询我在该问卷下已提交的答卷；未报名时返回 null，用于回显与修改 */
export function getMyResponse(id: string) {
  return request<QuestionnaireResponseVO | null>({
    url: `/questionnaires/${id}/my-response`,
    method: 'GET'
  })
}

/** 报名人员明细列表 */
export function listResponses(id: string, status?: number) {
  const url = status != null ? `/questionnaires/${id}/responses?status=${status}` : `/questionnaires/${id}/responses`
  return request<QuestionnaireResponseVO[]>({ url, method: 'GET' })
}

/** 报名统计看板 */
export function getStatistics(id: string) {
  return request<ResponseStatisticsVO>({ url: `/questionnaires/${id}/statistics`, method: 'GET' })
}

/** 导出报名人员 Excel */
export function exportResponses(id: string) {
  return request<Blob>({
    url: `/questionnaires/${id}/responses/export`,
    method: 'GET',
    responseType: 'blob'
  })
}
