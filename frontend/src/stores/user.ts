// Pinia 状态管理：用户登录态、token 与用户信息
import { defineStore } from 'pinia'
import type { LoginVO, UserInfo } from '@/types'

// 用户状态：token 为接口鉴权凭据，userInfo 承载昵称、角色与权限
interface UserState {
  token: string
  userInfo: UserInfo | null
}

export const useUserStore = defineStore('user', {
  // 初始态为未登录：token 空串、用户信息为空
  state: (): UserState => ({
    token: '',
    userInfo: null
  }),
  // getters 均为派生值，随 state 变化自动重算，不单独持久化
  getters: {
    // 是否已登录（仅以 token 是否存在判断）
    isLoggedIn: (state) => !!state.token,
    // 角色编码列表，供界面按角色做展示控制
    roles: (state) => state.userInfo?.roles ?? [],
    // 权限编码列表，路由守卫与 hasPermission 均基于它判断
    permissions: (state) => state.userInfo?.permissions ?? []
  },
  actions: {
    // 单独写入 token（如刷新登录态时）
    setToken(token: string) {
      this.token = token
    },
    // 单独写入用户信息（如守卫中刷新当前用户）
    setUserInfo(info: UserInfo) {
      this.userInfo = info
    },
    /** 登录/注册成功后写入完整用户信息（含角色与权限） */
    setLoginInfo(res: LoginVO) {
      this.token = res.token
      this.userInfo = {
        id: res.id,
        username: res.username,
        nickname: res.nickname,
        email: res.email,
        roles: res.roles ?? [],
        roleNames: res.roleNames ?? [],
        permissions: res.permissions ?? []
      }
    },
    /** 是否拥有指定权限 */
    hasPermission(code: string) {
      return this.permissions.includes(code)
    },
    // 退出登录：清空本地凭据，持久化数据同步失效
    logout() {
      this.token = ''
      this.userInfo = null
    }
  },
  // 会话存 sessionStorage：每个标签页一份登录态，同窗口多标签可分别登录不同账号
  // 【答辩·鉴权】为什么不用 localStorage：localStorage 同源共享，两个标签页会互相覆盖登录态；
  // sessionStorage 按标签页隔离，正好能"标签 A 登 admin、标签 B 登 member"做权限对比演示。
  // 【答辩·鉴权】persist 把 token/userInfo 序列化存进去，刷新页面自动恢复，不用重新登录。
  // 【答辩·鉴权】真实安全边界在后端：这里存的东西只是"请求时带上"，改了本地 state 也拿不到真权限。
  persist: {
    // 存储键名，避免与其他应用或旧版本数据冲突
    key: 'activity-assistant-user',
    storage: sessionStorage,
    // 按字段白名单持久化，getters 不入库
    paths: ['token', 'userInfo']
  }
})
