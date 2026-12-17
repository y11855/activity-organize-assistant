// Vue Router 路由表与登录/权限守卫
import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { useUserStore } from '@/stores'
import { getCurrentUser } from '@/api/auth'

/**
 * 后台主框架（侧边菜单 + 内容区）：用动态 import 懒加载，
 * 登录/注册等公开页不引入布局代码，减小首屏体积。
 */
const Layout = () => import('@/layouts/BasicLayout.vue')

/**
 * 路由 meta 字段约定：
 * - title：页面标题，同时用于 document.title 与侧边菜单文案；
 * - icon：Element Plus 图标组件名，由 main.ts 全局注册后按名称渲染；
 * - group：菜单分组名，同组的菜单在侧边栏聚合展示，缺省表示一级菜单；
 * - permission：访问所需权限编码，守卫据此校验，缺省表示仅需登录；
 * - hidden：不在菜单中展示，仅供详情、填写等二级页面使用；
 * - public：无需登录即可访问（登录、注册、404）。
 */
const routes: RouteRecordRaw[] = [
  // 认证模块（登录、注册）：meta.public 为 true，未登录也可访问
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/Login.vue'),
    meta: { title: '登录', public: true }
  },
  {
    path: '/register',
    name: 'register',
    component: () => import('@/views/Register.vue'),
    meta: { title: '注册', public: true }
  },
  // 业务主框架：登录后访问，子路由按业务模块分组
  {
    path: '/',
    component: Layout,
    // 根路径重定向到默认首页
    redirect: '/dashboard',
    children: [
      // 数据概览
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('@/views/Dashboard.vue'),
        meta: { title: '数据大屏', icon: 'DataLine', permission: 'activity:view' }
      },
      // 活动管理：列表、我参与的、详情、报名看板、活动资料
      {
        path: 'activities',
        name: 'activity-list',
        component: () => import('@/views/activity/ActivityList.vue'),
        meta: { title: '我的活动', icon: 'Calendar', permission: 'activity:view' }
      },
      {
        path: 'participations',
        name: 'my-participations',
        component: () => import('@/views/activity/MyParticipations.vue'),
        meta: { title: '我的参与', icon: 'Star', permission: 'activity:view' }
      },
      {
        path: 'activities/:id',
        name: 'activity-detail',
        component: () => import('@/views/activity/ActivityDetail.vue'),
        meta: { title: '活动详情', hidden: true, permission: 'activity:view' }
      },
      {
        path: 'activities/:id/registration',
        name: 'activity-registration',
        component: () => import('@/views/activity/RegistrationBoard.vue'),
        meta: { title: '报名人员看板', hidden: true, permission: 'questionnaire:view' }
      },
      {
        path: 'activities/:id/files',
        name: 'activity-files',
        component: () => import('@/views/activity/ActivityFiles.vue'),
        meta: { title: '活动资料', hidden: true, permission: 'activity:view' }
      },
      // 任务模块：任务分工与我的任务
      {
        path: 'tasks',
        name: 'task-list',
        component: () => import('@/views/task/TaskList.vue'),
        meta: { title: '任务分工', icon: 'List', permission: 'task:view' }
      },
      // 问卷模块：报名问卷列表与填写页
      {
        path: 'questionnaires',
        name: 'questionnaire-list',
        component: () => import('@/views/questionnaire/QuestionnaireList.vue'),
        meta: { title: '报名问卷', icon: 'Tickets', permission: 'questionnaire:view' }
      },
      {
        path: 'questionnaires/:id/fill',
        name: 'questionnaire-fill',
        component: () => import('@/views/questionnaire/QuestionnaireFill.vue'),
        meta: { title: '填写问卷', hidden: true, permission: 'questionnaire:view' }
      },
      // 全局搜索：由顶栏搜索框进入，不占侧边菜单
      {
        path: 'search',
        name: 'global-search',
        component: () => import('@/views/SearchResult.vue'),
        meta: { title: '搜索结果', hidden: true }
      },
      // 提醒模块：定时提醒列表
      {
        path: 'reminders',
        name: 'reminder-list',
        component: () => import('@/views/reminder/ReminderList.vue'),
        meta: { title: '定时提醒', icon: 'Bell', permission: 'reminder:view' }
      },
      // 系统管理：用户、角色权限、日志中心，统一归入「系统管理」菜单分组
      {
        path: 'system/users',
        name: 'system-users',
        component: () => import('@/views/system/UserManage.vue'),
        meta: { title: '用户管理', icon: 'User', group: '系统管理', permission: 'system:user:view' }
      },
      {
        path: 'system/roles',
        name: 'system-roles',
        component: () => import('@/views/system/RoleManage.vue'),
        meta: { title: '角色权限', icon: 'Key', group: '系统管理', permission: 'system:role:view' }
      },
      {
        path: 'logs',
        name: 'log-center',
        component: () => import('@/views/log/LogCenter.vue'),
        meta: { title: '日志中心', icon: 'Document', group: '系统管理', permission: 'log:view' }
      },
      // 403 兜底：已登录但缺少对应权限时由守卫跳转至此，不显示在菜单
      {
        path: '403',
        name: 'forbidden',
        component: () => import('@/views/Forbidden.vue'),
        meta: { title: '无权限', hidden: true }
      }
    ]
  },
  // 404 兜底：未匹配任何路由（含登录前访问的不存在地址）
  {
    path: '/:pathMatch(.*)*',
    name: 'not-found',
    component: () => import('@/views/NotFound.vue'),
    meta: { public: true }
  }
]

// history 模式：地址不带 #，需服务端把未匹配路径回退到 index.html
const router = createRouter({
  history: createWebHistory(),
  routes
})

/**
 * 全局前置守卫，按顺序判定：
 * 1. 设置页面标题；
 * 2. 公开页直接放行；
 * 3. 无 token 跳登录页；
 * 4. 会话缺权限信息时刷新当前用户；
 * 5. 校验 meta.permission，不通过跳 403。
 *
 * 【答辩·鉴权】全局前置守卫是前端权限的入口。
 *
 * 【答辩·鉴权】注意返回对象的重定向写法（Vue Router 4）：return true 放行、
 * return { name: 'login' } 跳转，而不是老版本的 next()。
 *
 * 【答辩·鉴权】第 4 步的"补拉权限"是真实兼容性处理：老版本持久化数据里没有 permissions 字段，
 * 升级后用户没重新登录，直接判权限会把所有人当成无权限、全部踢到 403 页。
 */
router.beforeEach(async (to) => {
  const userStore = useUserStore()
  const title = to.meta.title as string
  // 页面标题统一追加应用名，无标题时回退为应用名
  document.title = title ? `${title} - 活动管家` : '活动管家'

  // 公开页无需登录态
  if (to.meta.public) {
    return true
  }
  // 未登录：一律回到登录页
  if (!userStore.token) {
    return { name: 'login' }
  }
  // 旧会话（持久化数据不含权限）先刷新一次当前用户，避免误判为无权限
  if (!userStore.userInfo || !Array.isArray(userStore.userInfo.permissions)) {
    try {
      const me = await getCurrentUser()
      userStore.setUserInfo({
        id: me.id,
        username: me.username,
        nickname: me.nickname,
        roles: me.roles ?? [],
        roleNames: me.roleNames ?? [],
        permissions: me.permissions ?? []
      })
    } catch {
      userStore.logout()
      return { name: 'login' }
    }
  }
  // 取页面声明的权限编码，未声明则仅校验登录态
  const permission = to.meta.permission as string | undefined
  // 权限不足：跳转到 403 兜底页
  // 【答辩·鉴权】meta.permission 是路由表里给每条路由标的权限码（如 'system:user:view'），
  // 与后端 @RequiresPermissions 用的是同一套字符串 —— 前端控"看不看得到"，后端控"调不调得通"。
  if (permission && !userStore.hasPermission(permission)) {
    return { name: 'forbidden' }
  }
  return true
})

export default router
