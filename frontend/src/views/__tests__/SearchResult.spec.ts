import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus, { ElPagination } from 'element-plus'
import { createMemoryHistory, createRouter, type Router } from 'vue-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import SearchResult from '../SearchResult.vue'
import { globalSearch } from '@/api/search'
import type { GlobalSearchGroupVO, GlobalSearchItemVO, GlobalSearchVO } from '@/types'

vi.mock('@/api/search', () => ({
  globalSearch: vi.fn()
}))

const mockGlobalSearch = vi.mocked(globalSearch)

/** 所有模块默认 0 条，测试里按需覆盖 */
const EMPTY_COUNTS = { activity: 0, questionnaire: 0, task: 0, reminder: 0 }

function makeItem(overrides: Partial<GlobalSearchItemVO> = {}): GlobalSearchItemVO {
  return {
    id: '1',
    title: '测试结果',
    snippet: '测试摘要',
    route: '/activities/1',
    meta: '执行中',
    ...overrides
  }
}

function makeGroup(
  type: string,
  label: string,
  total: number,
  items: GlobalSearchItemVO[]
): GlobalSearchGroupVO {
  return { type, label, total, items }
}

function makeResponse(overrides: Partial<GlobalSearchVO> = {}): GlobalSearchVO {
  return {
    keyword: '夜跑',
    type: 'all',
    total: 0,
    page: 1,
    size: 5,
    counts: { ...EMPTY_COUNTS },
    groups: [],
    ...overrides
  }
}

async function createTestRouter(url: string): Promise<Router> {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/', name: 'home', component: { template: '<div />' } },
      { path: '/search', name: 'global-search', component: SearchResult },
      {
        path: '/activities/:id',
        name: 'activity-detail',
        component: { template: '<div />' }
      },
      {
        path: '/questionnaires/:id/fill',
        name: 'questionnaire-fill',
        component: { template: '<div />' }
      },
      { path: '/tasks', name: 'task-list', component: { template: '<div />' } },
      { path: '/reminders', name: 'reminder-list', component: { template: '<div />' } }
    ]
  })
  await router.push(url)
  await router.isReady()
  return router
}

async function mountAt(url: string) {
  const router = await createTestRouter(url)
  const wrapper = mount(SearchResult, {
    global: { plugins: [router, ElementPlus] }
  })
  await flushPromises()
  return { router, wrapper }
}

beforeEach(() => {
  localStorage.clear()
  mockGlobalSearch.mockReset()
})

describe('SearchResult', () => {
  it('关键词为空时展示初始提示，不请求接口', async () => {
    const { wrapper, router } = await mountAt('/search')

    expect(mockGlobalSearch).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('输入关键词开始搜索')
    expect(wrapper.find('.search-tabs').exists()).toBe(false)
    expect(router.currentRoute.value.query).toEqual({})
  })

  it('加载全部结果并渲染标签、分组、数量和关键词高亮', async () => {
    mockGlobalSearch.mockResolvedValue(
      makeResponse({
        total: 4,
        counts: { activity: 1, questionnaire: 1, task: 1, reminder: 1 },
        groups: [
          makeGroup('activity', '活动', 1, [
            makeItem({ id: '1001', title: '荧光夜跑', route: '/activities/1001' })
          ]),
          makeGroup('questionnaire', '报名问卷', 1, [
            makeItem({
              id: '2001',
              title: '荧光夜跑报名',
              route: '/questionnaires/2001/fill'
            })
          ]),
          makeGroup('task', '任务分工', 1, [
            makeItem({ id: '3002', title: '路线踩点', route: '/tasks' })
          ]),
          makeGroup('reminder', '定时提醒', 1, [
            makeItem({ id: '4001', title: '夜跑集合提醒', route: '/reminders' })
          ])
        ]
      })
    )

    const { wrapper } = await mountAt('/search?keyword=夜跑')

    expect(mockGlobalSearch).toHaveBeenCalledWith({
      keyword: '夜跑',
      type: 'all',
      page: 1,
      size: 10
    })
    expect(wrapper.text()).toContain('荧光夜跑')
    expect(wrapper.text()).toContain('荧光夜跑报名')
    expect(wrapper.text()).toContain('路线踩点')
    expect(wrapper.text()).toContain('夜跑集合提醒')
    expect(wrapper.find('.search-tabs').text()).toContain('活动')
    expect(wrapper.find('.search-tabs').text()).toContain('任务分工')
    expect(wrapper.findAll('mark').length).toBeGreaterThan(0)
  })

  it('后端没有返回某个模块的 count 时，不展示对应标签', async () => {
    mockGlobalSearch.mockResolvedValue(
      makeResponse({
        total: 1,
        counts: { activity: 1 },
        groups: [
          makeGroup('activity', '活动', 1, [
            makeItem({ id: '1001', title: '荧光夜跑', route: '/activities/1001' })
          ])
        ]
      })
    )

    const { wrapper } = await mountAt('/search?keyword=夜跑')

    const tabsText = wrapper.find('.search-tabs').text()
    expect(tabsText).toContain('活动')
    expect(tabsText).not.toContain('任务分工')
    expect(tabsText).not.toContain('定时提醒')
  })

  it('没有命中时展示空状态', async () => {
    mockGlobalSearch.mockResolvedValue(
      makeResponse({
        keyword: '不存在的活动',
        total: 0,
        counts: { activity: 0, questionnaire: 0, task: 0, reminder: 0 },
        groups: []
      })
    )

    const { wrapper } = await mountAt('/search?keyword=不存在的活动')

    expect(wrapper.text()).toContain('没有找到与「不存在的活动」相关的内容')
  })

  it('点击查看全部跳转到单模块分页', async () => {
    mockGlobalSearch.mockResolvedValue(
      makeResponse({
        total: 8,
        counts: { activity: 8, questionnaire: 0, task: 0, reminder: 0 },
        groups: [
          makeGroup('activity', '活动', 8, [
            makeItem({ id: '1', title: '条目一' }),
            makeItem({ id: '2', title: '条目二' })
          ])
        ]
      })
    )

    const { router, wrapper } = await mountAt('/search?keyword=夜跑')
    const viewAll = wrapper.findAll('button').find((button) => button.text().includes('查看全部'))
    expect(viewAll).toBeTruthy()

    await viewAll!.trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.query).toMatchObject({
      keyword: '夜跑',
      type: 'activity'
    })
    expect(mockGlobalSearch).toHaveBeenLastCalledWith({
      keyword: '夜跑',
      type: 'activity',
      page: 1,
      size: 10
    })
  })

  it('单模块分页触发后请求对应页码', async () => {
    const items = Array.from({ length: 10 }, (_, index) =>
      makeItem({ id: String(index + 1), title: `任务${index + 1}`, route: '/tasks' })
    )
    mockGlobalSearch.mockResolvedValue(
      makeResponse({
        keyword: '夜跑',
        type: 'task',
        total: 25,
        page: 1,
        size: 10,
        counts: { activity: 0, questionnaire: 0, task: 25, reminder: 0 },
        groups: [makeGroup('task', '任务分工', 25, items)]
      })
    )

    const { router, wrapper } = await mountAt('/search?keyword=夜跑&type=task&page=1')
    const pagination = wrapper.findComponent(ElPagination)
    expect(pagination.exists()).toBe(true)

    pagination.vm.$emit('current-change', 2)
    await flushPromises()

    expect(router.currentRoute.value.query).toMatchObject({
      keyword: '夜跑',
      type: 'task',
      page: '2'
    })
    expect(mockGlobalSearch).toHaveBeenLastCalledWith({
      keyword: '夜跑',
      type: 'task',
      page: 2,
      size: 10
    })
  })

  it('展示本地搜索历史，点击历史词会重新搜索', async () => {
    localStorage.setItem(
      'activity-assistant:search-history',
      JSON.stringify(['夜跑', '荧光'])
    )
    mockGlobalSearch.mockResolvedValue(makeResponse({ keyword: '夜跑', total: 0 }))

    const { router, wrapper } = await mountAt('/search')

    expect(wrapper.text()).toContain('最近搜索')
    const historyItem = wrapper
      .findAll('.search-page__history-item .el-tag')
      .find((item) => item.text() === '夜跑')
    expect(historyItem).toBeTruthy()

    await historyItem!.trigger('click')
    await flushPromises()

    expect(router.currentRoute.value.query.keyword).toBe('夜跑')
    expect(mockGlobalSearch).toHaveBeenCalledWith({
      keyword: '夜跑',
      type: 'all',
      page: 1,
      size: 10
    })
  })

  it('快速切换关键词时丢弃过期请求的响应', async () => {
    let resolveFirst: ((value: GlobalSearchVO) => void) | undefined
    let resolveSecond: ((value: GlobalSearchVO) => void) | undefined
    mockGlobalSearch
      .mockImplementationOnce(
        () =>
          new Promise<GlobalSearchVO>((resolve) => {
            resolveFirst = resolve
          })
      )
      .mockImplementationOnce(
        () =>
          new Promise<GlobalSearchVO>((resolve) => {
            resolveSecond = resolve
          })
      )

    const { router, wrapper } = await mountAt('/search?keyword=活动')
    await router.push('/search?keyword=任务')
    await flushPromises()

    expect(mockGlobalSearch).toHaveBeenCalledTimes(2)

    resolveSecond!(
      makeResponse({
        keyword: '任务',
        total: 1,
        counts: { activity: 0, questionnaire: 0, task: 1, reminder: 0 },
        groups: [
          makeGroup('task', '任务分工', 1, [
            makeItem({ title: '新结果', route: '/tasks' })
          ])
        ]
      })
    )
    await flushPromises()

    resolveFirst!(
      makeResponse({
        keyword: '活动',
        total: 1,
        counts: { activity: 1, questionnaire: 0, task: 0, reminder: 0 },
        groups: [
          makeGroup('activity', '活动', 1, [
            makeItem({ title: '旧结果', route: '/activities/1' })
          ])
        ]
      })
    )
    await flushPromises()

    expect(wrapper.text()).toContain('新结果')
    expect(wrapper.text()).not.toContain('旧结果')
  })
})
