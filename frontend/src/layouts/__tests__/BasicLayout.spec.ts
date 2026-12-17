// 组件测试：基础布局（按权限生成菜单、顶栏搜索、消息入口与退出登录）
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import ElementPlus, { ElDropdown, ElMessage } from 'element-plus'
import { afterEach, beforeEach, describe, expect, it, vi, type MockInstance } from 'vitest'

const { routerMock, routeState } = vi.hoisted(() => {
  const routeState = {
    path: '/dashboard',
    name: 'dashboard',
    query: {} as Record<string, string>,
    meta: { title: '数据大屏' }
  }
  const routerMock = {
    push: vi.fn(),
    getRoutes: () => [
      {
        children: [
          { path: 'dashboard', meta: { title: '数据大屏', permission: 'activity:view' } },
          { path: 'activities', meta: { title: '我的活动', permission: 'activity:view' } },
          { path: 'questionnaires', meta: { title: '报名问卷', permission: 'questionnaire:view' } },
          { path: 'profile', meta: { title: '个人中心' } },
          { path: 'hidden', meta: { title: '隐藏页面', hidden: true } },
          {
            path: 'system/users',
            meta: { title: '用户管理', group: '系统管理', permission: 'system:user:view' }
          },
          {
            path: 'system/roles',
            meta: { title: '角色权限', group: '系统管理', permission: 'system:role:view' }
          },
          {
            path: 'logs',
            meta: { title: '日志中心', group: '系统管理', permission: 'log:view' }
          }
        ]
      }
    ]
  }
  return { routerMock, routeState }
})

vi.mock('vue-router', () => ({
  useRoute: () => routeState,
  useRouter: () => routerMock
}))
vi.mock('@/api/message', () => ({
  listMyMessages: vi.fn(),
  getUnreadCount: vi.fn(),
  markMessageRead: vi.fn(),
  markAllMessagesRead: vi.fn()
}))
vi.mock('@/api/auth', () => ({
  logout: vi.fn(),
  getCurrentUser: vi.fn(),
  bindEmail: vi.fn(),
  sendBindEmailCode: vi.fn()
}))

import BasicLayout from '../BasicLayout.vue'
import { getCurrentUser, logout } from '@/api/auth'
import { getUnreadCount, listMyMessages } from '@/api/message'
import { useUserStore } from '@/stores'
import type { UserInfo } from '@/types'

const mockGetCurrentUser = vi.mocked(getCurrentUser)
const mockLogout = vi.mocked(logout)
const mockUnread = vi.mocked(getUnreadCount)
const mockMessages = vi.mocked(listMyMessages)

const userInfo: UserInfo = {
  id: '1',
  username: 'alice',
  nickname: '爱丽丝',
  roles: ['member'],
  roleNames: ['普通用户'],
  permissions: ['activity:view']
}

const mounted: VueWrapper[] = []
let warningSpy: MockInstance<typeof ElMessage.warning>

async function mountLayout() {
  const wrapper = mount(BasicLayout, {
    global: {
      plugins: [ElementPlus],
      stubs: { RouterView: { template: '<div />' } }
    }
  })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

beforeEach(() => {
  setActivePinia(createPinia())
  routerMock.push.mockReset()
  mockGetCurrentUser.mockReset()
  mockGetCurrentUser.mockRejectedValue(new Error('offline'))
  mockLogout.mockReset()
  mockLogout.mockResolvedValue(undefined)
  mockUnread.mockReset()
  mockUnread.mockResolvedValue('2')
  mockMessages.mockReset()
  mockMessages.mockResolvedValue([])
  warningSpy = vi.spyOn(ElMessage, 'warning').mockImplementation((() => ({ close: () => {} })) as any)
})

afterEach(() => {
  mounted.splice(0).forEach((wrapper) => wrapper.unmount())
})

describe('BasicLayout', () => {
  it('挂载时刷新当前用户与未读数', async () => {
    await mountLayout()

    expect(mockGetCurrentUser).toHaveBeenCalledTimes(1)
    expect(mockUnread).toHaveBeenCalledTimes(1)
  })

  it('一级菜单按权限过滤，无权限的分组整体隐藏', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    store.setUserInfo(userInfo)

    const wrapper = await mountLayout()
    const text = wrapper.text()

    expect(text).toContain('数据大屏')
    expect(text).toContain('我的活动')
    expect(text).toContain('个人中心')
    expect(text).not.toContain('报名问卷')
    expect(text).not.toContain('系统管理')
    expect(text).not.toContain('用户管理')
    expect(text).not.toContain('隐藏页面')
  })

  it('拥有分组菜单权限时只展示有权限的分组项', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    store.setUserInfo({
      ...userInfo,
      permissions: ['activity:view', 'system:user:view']
    })

    const wrapper = await mountLayout()
    const text = wrapper.text()

    expect(text).toContain('系统管理')
    expect(text).toContain('用户管理')
    expect(text).not.toContain('角色权限')
    expect(text).not.toContain('日志中心')
  })

  it('顶栏搜索：空关键词提示，非空关键词跳转全局搜索结果页', async () => {
    const wrapper = await mountLayout()
    const input = wrapper.find('input[placeholder="搜索活动、问卷、任务、提醒（Ctrl+K）"]')

    await input.setValue('   ')
    await input.trigger('keyup.enter')
    expect(warningSpy).toHaveBeenCalledWith('请输入搜索关键词')
    expect(routerMock.push).not.toHaveBeenCalled()

    await input.setValue('  夜跑  ')
    await input.trigger('keyup.enter')
    expect(routerMock.push).toHaveBeenCalledWith({
      name: 'global-search',
      query: { keyword: '夜跑' }
    })
  })

  it('点击消息铃铛打开抽屉并加载消息列表', async () => {
    const wrapper = await mountLayout()

    await wrapper.find('.layout__bell .el-icon').trigger('click')
    await flushPromises()

    expect(mockMessages).toHaveBeenCalledTimes(1)
  })

  it('退出登录命令会通知后端、清空本地登录态并跳转登录页', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    store.setUserInfo(userInfo)
    const wrapper = await mountLayout()

    wrapper.findComponent(ElDropdown).vm.$emit('command', 'logout')
    await flushPromises()

    expect(mockLogout).toHaveBeenCalledTimes(1)
    expect(store.token).toBe('')
    expect(store.userInfo).toBeNull()
    expect(routerMock.push).toHaveBeenCalledWith('/login')
  })
})
