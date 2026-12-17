// 组件测试：问卷列表页（列表加载、全文搜索与 search_after 游标分页）
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElPagination } from 'element-plus'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const { pushMock } = vi.hoisted(() => ({
  pushMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock })
}))
vi.mock('@/api/questionnaire', () => ({
  listMyQuestionnaires: vi.fn(),
  listPublishedQuestionnaires: vi.fn(),
  listRegisteredQuestionnaires: vi.fn(),
  listLikedQuestionnaires: vi.fn(),
  listRecommendedQuestionnaires: vi.fn(),
  updateQuestionnaire: vi.fn(),
  publishQuestionnaire: vi.fn(),
  closeQuestionnaire: vi.fn(),
  likeQuestionnaire: vi.fn(),
  unlikeQuestionnaire: vi.fn()
}))
vi.mock('@/api/file', () => ({
  uploadFile: vi.fn()
}))
vi.mock('@/api/activity', () => ({
  searchActivities: vi.fn()
}))

import QuestionnaireList from '../questionnaire/QuestionnaireList.vue'
import {
  listLikedQuestionnaires,
  listMyQuestionnaires,
  listPublishedQuestionnaires,
  listRecommendedQuestionnaires,
  listRegisteredQuestionnaires
} from '@/api/questionnaire'
import { searchActivities } from '@/api/activity'
import type { ActivitySearchVO, PageVO, QuestionnaireVO } from '@/types'

const mockPublished = vi.mocked(listPublishedQuestionnaires)
const mockMine = vi.mocked(listMyQuestionnaires)
const mockRegistered = vi.mocked(listRegisteredQuestionnaires)
const mockLiked = vi.mocked(listLikedQuestionnaires)
const mockRecommended = vi.mocked(listRecommendedQuestionnaires)
const mockSearch = vi.mocked(searchActivities)

const emptyQuestionnairePage: PageVO<QuestionnaireVO> = {
  records: [],
  total: 0,
  page: 1,
  size: 20
}

function makeQuestionnaire(overrides: Partial<QuestionnaireVO> = {}): QuestionnaireVO {
  return {
    id: 'q1',
    activityid: 'a1',
    activityTitle: '社团招新',
    title: '活动报名问卷',
    status: 1,
    responseCount: 3,
    likeCount: 2,
    liked: false,
    registered: false,
    createTime: '2026-12-17 10:00:00',
    ...overrides
  }
}

function makeSearchItem(overrides: Partial<ActivitySearchVO> = {}): ActivitySearchVO {
  return {
    id: 'a1',
    title: '荧光夜跑',
    questionnaireId: 'q1',
    ...overrides
  }
}

function searchPage(
  records: ActivitySearchVO[],
  total: number,
  searchAfter?: string
): PageVO<ActivitySearchVO> {
  return {
    records,
    total,
    page: 1,
    size: 20,
    ...(searchAfter ? { searchAfter } : {})
  }
}

const mounted: VueWrapper[] = []

async function mountList() {
  const wrapper = mount(QuestionnaireList, { global: { plugins: [ElementPlus] } })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

function searchButton(wrapper: VueWrapper) {
  return wrapper.findAll('button').find((button) => button.text() === '搜索')!
}

async function submitSearch(wrapper: VueWrapper, keyword: string) {
  await wrapper
    .find('input[placeholder="搜索活动名称、介绍、地点"]')
    .setValue(keyword)
  await searchButton(wrapper).trigger('click')
  await flushPromises()
}

beforeEach(() => {
  pushMock.mockReset()
  mockPublished.mockReset()
  mockMine.mockReset()
  mockRegistered.mockReset()
  mockLiked.mockReset()
  mockRecommended.mockReset()
  mockSearch.mockReset()

  mockPublished.mockResolvedValue(emptyQuestionnairePage)
  mockMine.mockResolvedValue(emptyQuestionnairePage)
  mockRegistered.mockResolvedValue(emptyQuestionnairePage)
  mockLiked.mockResolvedValue(emptyQuestionnairePage)
  mockRecommended.mockResolvedValue(emptyQuestionnairePage)
})

afterEach(() => {
  mounted.splice(0).forEach((wrapper) => wrapper.unmount())
})

describe('QuestionnaireList', () => {
  it('挂载后加载全部已发布问卷并渲染列表', async () => {
    mockPublished.mockResolvedValue({
      records: [makeQuestionnaire()],
      total: 1,
      page: 1,
      size: 20
    })

    const wrapper = await mountList()

    expect(mockPublished).toHaveBeenCalledWith({ page: 1, size: 20 })
    expect(wrapper.text()).toContain('社团招新')
    expect(wrapper.text()).toContain('报名人数：3')
  })

  it('搜索后按 search_after 游标连续翻页，跳页时回退普通 page 分页', async () => {
    mockSearch
      .mockResolvedValueOnce(searchPage([makeSearchItem()], 60, 'cursor-1'))
      .mockResolvedValueOnce(searchPage([makeSearchItem({ id: 'a2' })], 60, 'cursor-2'))
      .mockResolvedValueOnce(searchPage([makeSearchItem({ id: 'a3' })], 60, 'cursor-3'))
      .mockResolvedValueOnce(searchPage([makeSearchItem({ id: 'a4' })], 60))

    const wrapper = await mountList()
    await submitSearch(wrapper, '夜跑')

    expect(mockSearch).toHaveBeenNthCalledWith(1, {
      keyword: '夜跑',
      page: 1,
      size: 20
    })
    const pagination = wrapper.findComponent(ElPagination)
    expect(pagination.exists()).toBe(true)

    pagination.vm.$emit('update:current-page', 2)
    await flushPromises()
    expect(mockSearch).toHaveBeenNthCalledWith(2, {
      keyword: '夜跑',
      page: 2,
      size: 20,
      searchAfter: 'cursor-1'
    })

    wrapper.findComponent(ElPagination).vm.$emit('update:current-page', 3)
    await flushPromises()
    expect(mockSearch).toHaveBeenNthCalledWith(3, {
      keyword: '夜跑',
      page: 3,
      size: 20,
      searchAfter: 'cursor-2'
    })

    // 第 4 页的游标尚未产生，跳页时不携带 searchAfter
    wrapper.findComponent(ElPagination).vm.$emit('update:current-page', 5)
    await flushPromises()
    expect(mockSearch).toHaveBeenLastCalledWith({
      keyword: '夜跑',
      page: 5,
      size: 20
    })
  })

  it('每页条数变化后清空游标，后续翻页不再携带 searchAfter', async () => {
    mockSearch
      .mockResolvedValueOnce(searchPage([makeSearchItem()], 60, 'cursor-1'))
      .mockResolvedValueOnce(searchPage([makeSearchItem({ id: 'a2' })], 60, 'cursor-2'))
      .mockResolvedValueOnce(searchPage([makeSearchItem({ id: 'a3' })], 60))

    const wrapper = await mountList()
    await submitSearch(wrapper, '夜跑')

    wrapper.findComponent(ElPagination).vm.$emit('update:current-page', 2)
    await flushPromises()
    expect(mockSearch).toHaveBeenLastCalledWith({
      keyword: '夜跑',
      page: 2,
      size: 20,
      searchAfter: 'cursor-1'
    })

    wrapper.findComponent(ElPagination).vm.$emit('update:page-size', 10)
    await nextTick()
    await flushPromises()

    // 条数变化后旧游标失效；当前页仍为第 2 页，但请求不能再带 cursor
    expect(mockSearch).toHaveBeenLastCalledWith({
      keyword: '夜跑',
      page: 2,
      size: 10
    })
  })

  it('空关键词提交视为退出搜索，不请求搜索接口', async () => {
    const wrapper = await mountList()

    await submitSearch(wrapper, '   ')

    expect(mockSearch).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('暂无已发布的报名问卷')
  })
})
