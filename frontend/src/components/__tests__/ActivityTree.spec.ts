// 组件测试：活动分解树的数据组装（四个数据源 Mock，覆盖概况/任务/物料/问卷/文件/事件六类节点）
import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import ActivityTree from '../ActivityTree.vue'
import type { ActivityVO, ActivityFileVO, QuestionnaireVO } from '@/types'

vi.mock('@/api/activity', () => ({
  getActivityDetail: vi.fn(),
  listEventLogs: vi.fn()
}))
vi.mock('@/api/file', () => ({
  listActivityFiles: vi.fn()
}))
vi.mock('@/api/questionnaire', () => ({
  listQuestionnaires: vi.fn()
}))

import { getActivityDetail, listEventLogs } from '@/api/activity'
import { listActivityFiles } from '@/api/file'
import { listQuestionnaires } from '@/api/questionnaire'

/** 树节点结构（与组件内部 TreeNode 对应，仅取断言需要的字段） */
interface TreeNode {
  key: string
  label: string
  extra?: string
  tag?: { text: string; type: string }
  children?: TreeNode[]
}

const activity = {
  id: '100',
  creatorid: '1',
  title: '社团招新',
  status: 2,
  startTime: '2026-12-20 18:00:00',
  endTime: '2026-12-20 21:00:00',
  location: '风雨操场',
  expectedCount: 80,
  memberNames: ['张三', '李四'],
  tasks: [{ id: '1', title: '采购物资', assigneeName: '张三', deadline: '2026-12-18 12:00:00', status: 1 }],
  materials: [{ id: '1', name: '横幅', quantity: 2, unit: '条', unitPrice: 30 }]
} as unknown as ActivityVO

const files = [{ id: '1', name: '策划书.pdf', size: 2097152, uploaderName: '张三' }] as unknown as ActivityFileVO[]
const questionnaires = [
  { id: '1', activityid: '100', title: '招新报名', status: 1, responseCount: 36 }
] as unknown as QuestionnaireVO[]
const eventLogs = [
  { id: '1', activityId: '100', eventType: 2, content: '确定场地', occurredAt: '2026-12-10 09:00:00' }
]

/** 顶层节点在树数组中的位置 */
const ROOT = 0

/* eslint-disable @typescript-eslint/no-explicit-any */
/** 取出 ElTree 收到的 data 属性，避免依赖组件内部状态 */
function treeData(wrapper: any): TreeNode[] {
  return wrapper.findComponent({ name: 'ElTree' }).props('data') as TreeNode[]
}
/* eslint-enable @typescript-eslint/no-explicit-any */

function rootOf(wrapper: unknown): TreeNode {
  return treeData(wrapper)[ROOT]
}

describe('ActivityTree', () => {
  beforeEach(() => {
    vi.mocked(getActivityDetail).mockResolvedValue(activity)
    vi.mocked(listActivityFiles).mockResolvedValue(files)
    vi.mocked(listQuestionnaires).mockResolvedValue(questionnaires)
    vi.mocked(listEventLogs).mockResolvedValue(eventLogs)
  })

  function mountTree() {
    return mount(ActivityTree, {
      props: { activityId: '100' },
      global: {
        directives: { loading: {} },
        stubs: { ElTree: { name: 'ElTree', props: ['data'], template: '<div />' }, ElIcon: true, ElTag: true, ElEmpty: true }
      }
    })
  }

  it('按活动数据组装出根节点与六个分支', async () => {
    const wrapper = mountTree()
    await flushPromises()

    const root = rootOf(wrapper)
    expect(root.label).toBe('社团招新')
    expect(root.tag?.text).toBe('执行中')
    expect(root.children?.map((node) => node.key)).toEqual([
      'overview',
      'tasks',
      'materials',
      'questionnaires',
      'files',
      'events'
    ])
  })

  it('概况节点展示时间、地点、人数与成员', async () => {
    const wrapper = mountTree()
    await flushPromises()

    const overview = rootOf(wrapper).children?.[0].children ?? []
    expect(overview.map((node) => node.key)).toEqual(['time', 'location', 'count', 'members'])
    expect(overview[1].extra).toBe('风雨操场')
    expect(overview[2].extra).toBe('80 人')
    expect(overview[3].extra).toBe('张三、李四')
  })

  it('任务节点带上负责人、截止时间与状态标签', async () => {
    const wrapper = mountTree()
    await flushPromises()

    const tasksNode = rootOf(wrapper).children?.[1]
    expect(tasksNode?.label).toBe('任务分工（1）')
    expect(tasksNode?.children?.[0].label).toBe('采购物资')
    expect(tasksNode?.children?.[0].extra).toContain('负责人：张三')
    expect(tasksNode?.children?.[0].tag?.text).toBe('进行中')
  })

  it('物料、问卷、文件、事件节点按数据渲染', async () => {
    const wrapper = mountTree()
    await flushPromises()

    const groups = rootOf(wrapper).children ?? []
    expect(groups[2].children?.[0].extra).toBe('2条 · 单价 ¥30')
    expect(groups[3].children?.[0].extra).toBe('报名 36 人')
    expect(groups[3].children?.[0].tag?.text).toBe('已发布')
    expect(groups[4].children?.[0].extra).toBe('2.0MB · 张三')
    expect(groups[5].children?.[0].label).toBe('确定场地')
    expect(groups[5].children?.[0].tag?.text).toBe('关键节点')
  })

  it('数据源失败时保留空态提示，不抛异常', async () => {
    vi.mocked(getActivityDetail).mockRejectedValue(new Error('network'))
    vi.mocked(listQuestionnaires).mockRejectedValue(new Error('network'))

    const wrapper = mountTree()
    await flushPromises()

    // 活动详情失败时整棵树的根节点不存在，组件应渲染空态而不是崩溃
    expect(wrapper.findComponent({ name: 'ElTree' }).exists()).toBe(false)
  })
})
