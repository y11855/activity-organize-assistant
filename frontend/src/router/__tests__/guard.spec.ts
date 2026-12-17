// 单元测试：路由全局前置守卫（登录态、公开页、权限缺失补拉、403 与 404 兜底）
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('@/api/auth', () => ({
  getCurrentUser: vi.fn()
}))
vi.mock('@/views/Login.vue', () => ({
  default: { name: 'LoginView', template: '<div />' }
}))
vi.mock('@/views/Register.vue', () => ({
  default: { name: 'RegisterView', template: '<div />' }
}))
vi.mock('@/views/Forbidden.vue', () => ({
  default: { name: 'ForbiddenView', template: '<div />' }
}))
vi.mock('@/views/NotFound.vue', () => ({
  default: { name: 'NotFoundView', template: '<div />' }
}))
vi.mock('@/views/Dashboard.vue', () => ({
  default: { name: 'DashboardView', template: '<div />' }
}))
vi.mock('@/views/SearchResult.vue', () => ({
  default: { name: 'SearchResultView', template: '<div />' }
}))
vi.mock('@/layouts/BasicLayout.vue', () => ({
  default: { name: 'BasicLayout', template: '<router-view />' }
}))

import router from '../index'
import { getCurrentUser } from '@/api/auth'
import { useUserStore } from '@/stores'
import type { LoginVO, UserInfo } from '@/types'

const mockGetCurrentUser = vi.mocked(getCurrentUser)

const me: LoginVO = {
  token: 'token-1',
  id: '1',
  username: 'alice',
  nickname: '爱丽丝',
  email: 'alice@example.com',
  roles: ['member'],
  roleNames: ['普通用户'],
  permissions: ['activity:view']
}

const userInfo: UserInfo = {
  id: '1',
  username: 'alice',
  nickname: '爱丽丝',
  roles: ['member'],
  roleNames: ['普通用户'],
  permissions: ['activity:view']
}

beforeEach(async () => {
  setActivePinia(createPinia())
  mockGetCurrentUser.mockReset()
  await router.replace('/login')
})

describe('路由守卫', () => {
  it('公开页无需登录即可访问，并设置页面标题', async () => {
    await router.push('/register')

    expect(router.currentRoute.value.name).toBe('register')
    expect(document.title).toBe('注册 - 活动管家')
    expect(mockGetCurrentUser).not.toHaveBeenCalled()
  })

  it('未登录访问受保护页面时跳转登录页', async () => {
    await router.push('/dashboard')

    expect(router.currentRoute.value.name).toBe('login')
    expect(mockGetCurrentUser).not.toHaveBeenCalled()
  })

  it('已登录但会话缺少用户信息时先补拉当前用户，再校验权限', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    mockGetCurrentUser.mockResolvedValue(me)

    await router.push('/dashboard')

    expect(mockGetCurrentUser).toHaveBeenCalledTimes(1)
    expect(store.userInfo).toEqual({
      id: '1',
      username: 'alice',
      nickname: '爱丽丝',
      roles: ['member'],
      roleNames: ['普通用户'],
      permissions: ['activity:view']
    })
    expect(store.permissions).toEqual(['activity:view'])
    expect(router.currentRoute.value.name).toBe('dashboard')
    expect(document.title).toBe('数据大屏 - 活动管家')
  })

  it('旧版本地会话缺少 permissions 数组时也触发补拉，避免误判为无权限', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    store.setUserInfo({ ...userInfo, permissions: undefined } as unknown as UserInfo)
    mockGetCurrentUser.mockResolvedValue(me)

    await router.push('/dashboard')

    expect(mockGetCurrentUser).toHaveBeenCalledTimes(1)
    expect(store.permissions).toEqual(['activity:view'])
    expect(router.currentRoute.value.name).toBe('dashboard')
  })

  it('补拉当前用户失败时清空登录态并回到登录页', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    mockGetCurrentUser.mockRejectedValue(new Error('expired'))

    await router.push('/dashboard')

    expect(store.token).toBe('')
    expect(store.userInfo).toBeNull()
    expect(router.currentRoute.value.name).toBe('login')
  })

  it('已登录但缺少路由声明的权限时跳转 403', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    store.setUserInfo(userInfo)

    await router.push('/system/users')

    expect(router.currentRoute.value.name).toBe('forbidden')
    expect(mockGetCurrentUser).not.toHaveBeenCalled()
  })

  it('拥有路由声明的权限时正常进入目标页面', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    store.setUserInfo(userInfo)

    await router.push('/dashboard')

    expect(router.currentRoute.value.name).toBe('dashboard')
  })

  it('路由未声明权限时仅校验登录态', async () => {
    const store = useUserStore()
    store.setToken('token-1')
    store.setUserInfo({ ...userInfo, permissions: [] })

    await router.push('/search')

    expect(router.currentRoute.value.name).toBe('global-search')
  })

  it('未匹配路径进入 404 公开页，标题回退为应用名', async () => {
    await router.push('/not-exist-page')

    expect(router.currentRoute.value.name).toBe('not-found')
    expect(document.title).toBe('活动管家')
  })
})
