// 单元测试：用户状态（登录态、角色/权限 getter、登录信息写入与登出清理）
import { createPinia, setActivePinia } from 'pinia'
import piniaPluginPersist from 'pinia-plugin-persistedstate'
import { createApp, nextTick } from 'vue'
import { beforeEach, describe, expect, it } from 'vitest'
import { useUserStore } from '../user'
import type { LoginVO, UserInfo } from '@/types'

const loginInfo: LoginVO = {
  token: 'token-1',
  id: '1',
  username: 'alice',
  nickname: '爱丽丝',
  email: 'alice@example.com',
  roles: ['admin'],
  roleNames: ['管理员'],
  permissions: ['activity:view', 'system:user:view']
}

const userInfo: UserInfo = {
  id: '2',
  username: 'bob',
  nickname: '鲍勃',
  roles: ['member'],
  roleNames: ['普通用户'],
  permissions: ['activity:view']
}

/** Pinia 插件需要随应用安装后才会生效，测试里用空应用触发 install */
function createPersistentPinia() {
  const pinia = createPinia()
  pinia.use(piniaPluginPersist)
  createApp({}).use(pinia)
  setActivePinia(pinia)
  return pinia
}

beforeEach(() => {
  sessionStorage.clear()
  setActivePinia(createPinia())
})

describe('useUserStore', () => {
  it('初始状态为未登录，角色与权限为空数组', () => {
    const store = useUserStore()

    expect(store.token).toBe('')
    expect(store.userInfo).toBeNull()
    expect(store.isLoggedIn).toBe(false)
    expect(store.roles).toEqual([])
    expect(store.permissions).toEqual([])
    expect(store.hasPermission('activity:view')).toBe(false)
  })

  it('setLoginInfo 写入 token、用户信息并计算权限', () => {
    const store = useUserStore()

    store.setLoginInfo(loginInfo)

    expect(store.token).toBe('token-1')
    expect(store.isLoggedIn).toBe(true)
    expect(store.userInfo).toEqual({
      id: '1',
      username: 'alice',
      nickname: '爱丽丝',
      email: 'alice@example.com',
      roles: ['admin'],
      roleNames: ['管理员'],
      permissions: ['activity:view', 'system:user:view']
    })
    expect(store.roles).toEqual(['admin'])
    expect(store.permissions).toEqual(['activity:view', 'system:user:view'])
    expect(store.hasPermission('activity:view')).toBe(true)
    expect(store.hasPermission('log:view')).toBe(false)
  })

  it('setLoginInfo 对缺失的角色/权限数组使用空数组兜底', () => {
    const store = useUserStore()

    store.setLoginInfo({
      token: 'token-2',
      id: '3',
      username: 'carol',
      nickname: '卡罗尔'
    } as LoginVO)

    expect(store.userInfo?.roles).toEqual([])
    expect(store.userInfo?.roleNames).toEqual([])
    expect(store.userInfo?.permissions).toEqual([])
    expect(store.roles).toEqual([])
    expect(store.permissions).toEqual([])
    expect(store.hasPermission('activity:view')).toBe(false)
  })

  it('setToken 与 setUserInfo 可分别更新登录态', () => {
    const store = useUserStore()

    store.setToken('token-3')
    expect(store.token).toBe('token-3')
    expect(store.isLoggedIn).toBe(true)

    store.setUserInfo(userInfo)
    expect(store.userInfo).toEqual(userInfo)
    expect(store.roles).toEqual(['member'])
    expect(store.permissions).toEqual(['activity:view'])
  })

  it('logout 清空 token、用户信息与派生权限', () => {
    const store = useUserStore()
    store.setLoginInfo(loginInfo)

    store.logout()

    expect(store.token).toBe('')
    expect(store.userInfo).toBeNull()
    expect(store.isLoggedIn).toBe(false)
    expect(store.roles).toEqual([])
    expect(store.permissions).toEqual([])
    expect(store.hasPermission('activity:view')).toBe(false)
  })

  it('登录态按字段持久化到 sessionStorage，并能在新会话恢复', async () => {
    createPersistentPinia()
    const store = useUserStore()
    store.setLoginInfo(loginInfo)
    await nextTick()

    const saved = JSON.parse(sessionStorage.getItem('activity-assistant-user') ?? 'null')
    expect(saved.token).toBe('token-1')
    expect(saved.userInfo.username).toBe('alice')
    expect(saved.userInfo.permissions).toEqual(loginInfo.permissions)
    // getters 不进入持久化数据
    expect(saved.isLoggedIn).toBeUndefined()

    createPersistentPinia()
    const restored = useUserStore()

    expect(restored.token).toBe('token-1')
    expect(restored.userInfo?.username).toBe('alice')
    expect(restored.permissions).toEqual(loginInfo.permissions)
    expect(restored.isLoggedIn).toBe(true)
  })
})
