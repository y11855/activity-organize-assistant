<!-- 基础布局组件：侧边菜单 + 顶栏 + 消息中心，承载业务页面出口 -->
<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores'
import { ElMessage } from 'element-plus'
import { listMyMessages, getUnreadCount, markMessageRead, markAllMessagesRead } from '@/api/message'
import {
  logout as apiLogout,
  getCurrentUser,
  bindEmail as apiBindEmail,
  sendBindEmailCode
} from '@/api/auth'
import type { MessageVO } from '@/types'
import { debounce, formatDate, messageTarget } from '@/utils'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

// ===== 顶栏全局搜索 =====
/** 顶栏搜索框关键词，进入搜索结果页后与地址栏保持同步 */
const globalKeyword = ref('')
/** 搜索输入框实例：Ctrl+K 快捷键聚焦用 */
const searchInputRef = ref<{ focus: () => void } | null>(null)

/** 提交顶栏搜索：关键词为空时提示，否则跳转到全局搜索结果页 */
function onGlobalSearch() {
  const keyword = globalKeyword.value.trim()
  if (!keyword) {
    ElMessage.warning('请输入搜索关键词')
    return
  }
  router.push({ name: 'global-search', query: { keyword } })
}

/** Ctrl+K / Cmd+K 聚焦搜索框，避免用户必须先用鼠标点输入框 */
function onSearchShortcut(event: KeyboardEvent) {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault()
    searchInputRef.value?.focus()
  }
}

/** 在搜索结果页时同步地址栏关键词，保证顶栏与页面内容一致 */
watch(
  () => route.query.keyword,
  (value) => {
    if (route.name === 'global-search') {
      globalKeyword.value = typeof value === 'string' ? value : ''
    }
  },
  { immediate: true }
)

/** 菜单项：path 为路由地址，title 为菜单名称，icon 为 Element Plus 图标名 */
interface MenuItem {
  path: string
  title: string
  icon?: string
}

/** 一级菜单（无分组，按权限过滤） */
// 【答辩·鉴权】菜单不是手写数组，而是从路由表 router.getRoutes() 反推出来的：
// "加一个页面 = 加一条路由"，菜单和权限自动跟着走，不会出现"路由有、菜单漏配"的不一致。
// 【答辩·鉴权】computed 依赖 userStore.permissions，权限一变菜单自动重算（Vue 响应式）。
const topMenus = computed(() => {
  const items = router.getRoutes()
    .flatMap((r) => r.children ?? [])
    .filter((r) => !r.meta?.hidden && !r.meta?.group)
    .filter((r) => {
      const permission = r.meta?.permission as string | undefined
      return !permission || userStore.hasPermission(permission)
    })
    .map<MenuItem>((r) => ({
      path: '/' + r.path,
      title: r.meta?.title as string,
      icon: r.meta?.icon as string | undefined
    }))
  return items
})

/** 分组菜单（如「系统管理」），整组无可见项时不渲染 */
const menuGroups = computed(() => {
  const groups: { name: string; items: MenuItem[] }[] = []
  router.getRoutes()
    .flatMap((r) => r.children ?? [])
    .filter((r) => !r.meta?.hidden && r.meta?.group)
    .filter((r) => {
      const permission = r.meta?.permission as string | undefined
      return !permission || userStore.hasPermission(permission)
    })
    .forEach((r) => {
      const name = r.meta?.group as string
      let group = groups.find((g) => g.name === name)
      if (!group) {
        group = { name, items: [] }
        groups.push(group)
      }
      group.items.push({
        path: '/' + r.path,
        title: r.meta?.title as string,
        icon: r.meta?.icon as string | undefined
      })
    })
  return groups
})

/** 拉取当前用户信息并覆盖本地缓存，同时决定是否弹出绑定邮箱提醒 */
async function refreshCurrentUser() {
  try {
    const me = await getCurrentUser()
    userStore.setUserInfo({
      id: me.id,
      username: me.username,
      nickname: me.nickname,
      email: me.email,
      roles: me.roles ?? [],
      roleNames: me.roleNames ?? [],
      permissions: me.permissions ?? []
    })
    // 未绑定邮箱时每次进入系统都提醒一次，可点「稍后再说」跳过
    if (!me.email) {
      openBindDialog()
    }
  } catch {
    // 静默失败：权限以本地缓存为准，接口侧仍会兜底校验
  }
}

// ===== 绑定邮箱 =====
// 弹窗状态：bindCountdown 控制验证码按钮的倒计时禁用
const bindVisible = ref(false)
const bindLoading = ref(false)
const bindCountdown = ref(0)
const bindForm = ref({ email: '', code: '' })

/** 打开绑定邮箱弹窗并重置表单与倒计时 */
function openBindDialog() {
  bindForm.value = { email: '', code: '' }
  bindCountdown.value = 0
  bindVisible.value = true
}

/** 发送绑定邮箱验证码，成功后开始 60 秒倒计时 */
async function onSendBindCode() {
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(bindForm.value.email)) {
    ElMessage.warning('请输入正确的邮箱')
    return
  }
  if (bindCountdown.value > 0) return
  try {
    await sendBindEmailCode(bindForm.value.email)
    ElMessage.success('验证码已发送，请查收邮箱')
    bindCountdown.value = 60
    const timer = setInterval(() => {
      bindCountdown.value--
      if (bindCountdown.value <= 0) clearInterval(timer)
    }, 1000)
  } catch {
    // 拦截器统一提示
  }
}

/** 提交绑定邮箱，成功后同步本地用户信息中的邮箱字段 */
async function onSubmitBind() {
  if (!bindForm.value.email || !bindForm.value.code) {
    ElMessage.warning('请输入邮箱和验证码')
    return
  }
  if (bindLoading.value) return
  bindLoading.value = true
  try {
    const res = await apiBindEmail({ email: bindForm.value.email, code: bindForm.value.code })
    if (userStore.userInfo) {
      userStore.userInfo.email = res.email
    }
    bindVisible.value = false
    ElMessage.success('邮箱绑定成功，下次可用邮箱验证码登录')
  } catch {
    // 拦截器统一提示
  } finally {
    bindLoading.value = false
  }
}

// ===== 消息中心 =====
// 抽屉状态、消息列表、未读数与轮询定时器
const drawerVisible = ref(false)
const messages = ref<MessageVO[]>([])
const unreadCount = ref(0)
const messagesLoading = ref(false)
let pollTimer: ReturnType<typeof setInterval> | undefined

/** 刷新未读消息数，失败静默处理以免轮询频繁弹错 */
async function refreshUnread() {
  try {
    unreadCount.value = Number(await getUnreadCount())
  } catch {
    // 静默失败，避免轮询打扰
  }
}

/** 打开消息抽屉并加载最新消息列表 */
async function openDrawer() {
  drawerVisible.value = true
  messagesLoading.value = true
  try {
    messages.value = await listMyMessages()
  } finally {
    messagesLoading.value = false
  }
}

/** 标记单条消息为已读，并同步刷新未读数 */
async function doReadMessage(msg: MessageVO) {
  if (msg.readStatus === 0) {
    await markMessageRead(msg.id)
    msg.readStatus = 1
    refreshUnread()
  }
}

/**
 * 点击消息：先标记已读，再跳到对应业务模块。
 * 标已读失败不阻断跳转；没有对应模块（如系统通知）时只标记已读。
 */
function onClickMessage(msg: MessageVO) {
  doReadMessage(msg).catch(() => {
    // 失败提示由请求拦截器统一处理
  })
  const target = messageTarget(msg)
  if (!target) {
    return
  }
  drawerVisible.value = false
  router.push(target)
}

/** 全部标记已读，并把本地列表状态同步为已读 */
async function doReadAll() {
  await markAllMessagesRead()
  messages.value.forEach((m) => (m.readStatus = 1))
  refreshUnread()
}

const onReadAll = debounce(doReadAll, 300)

/** 退出登录：通知后端注销，清空本地登录态并跳转登录页 */
function onLogout() {
  apiLogout().catch(() => {})
  userStore.logout()
  router.push('/login')
}

/** 头像菜单命令分发：我的参与、绑定邮箱与退出登录 */
function onUserCommand(command: string) {
  if (command === 'participations') {
    router.push({ name: 'my-participations' })
    return
  }
  if (command === 'bindEmail') {
    openBindDialog()
    return
  }
  if (command === 'logout') {
    onLogout()
  }
}

onMounted(() => {
  // 进入布局时刷新一次权限，管理员调整授权后可即时生效
  refreshCurrentUser()
  refreshUnread()
  pollTimer = setInterval(refreshUnread, 30000)
  window.addEventListener('keydown', onSearchShortcut)
})

onUnmounted(() => {
  if (pollTimer) clearInterval(pollTimer)
  window.removeEventListener('keydown', onSearchShortcut)
})
</script>

<template>
  <el-container class="layout">
    <!-- 侧边栏：Logo 与按权限过滤后的菜单 -->
    <el-aside :width="`var(--app-sidebar-width)`" class="layout__aside">
      <div class="layout__logo">活动管家</div>
      <el-menu
        :default-active="route.path"
        router
        background-color="transparent"
        text-color="var(--el-text-color-regular)"
        active-text-color="var(--el-color-primary-dark-2)"
      >
        <el-menu-item v-for="m in topMenus" :key="m.path" :index="m.path">
          <el-icon v-if="m.icon">
            <component :is="m.icon" />
          </el-icon>
          <span>{{ m.title }}</span>
        </el-menu-item>
        <el-sub-menu v-for="g in menuGroups" :key="g.name" :index="g.name">
          <template #title>
            <el-icon><Setting /></el-icon>
            <span>{{ g.name }}</span>
          </template>
          <el-menu-item v-for="m in g.items" :key="m.path" :index="m.path">
            <el-icon v-if="m.icon">
              <component :is="m.icon" />
            </el-icon>
            <span>{{ m.title }}</span>
          </el-menu-item>
        </el-sub-menu>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="layout__header">
        <!-- 顶栏：当前页标题、全局搜索、消息铃铛与用户下拉菜单 -->
        <div class="layout__header-left">
          <span class="layout__page-title">{{ route.meta?.title }}</span>
          <el-input
            ref="searchInputRef"
            v-model="globalKeyword"
            class="layout__search"
            placeholder="搜索活动、问卷、任务、提醒（Ctrl+K）"
            clearable
            @keyup.enter="onGlobalSearch"
          >
            <template #prefix>
              <el-icon><Search /></el-icon>
            </template>
            <template #suffix>
              <el-icon class="layout__search-btn" @click="onGlobalSearch"><Search /></el-icon>
            </template>
          </el-input>
        </div>
        <div class="layout__right">
          <el-badge :value="unreadCount" :hidden="unreadCount === 0" :max="99" class="layout__bell">
            <el-icon :size="20" style="cursor: pointer" @click="openDrawer"><Bell /></el-icon>
          </el-badge>
          <el-dropdown @command="onUserCommand">
            <span class="layout__user">{{ userStore.userInfo?.nickname || '用户' }}</span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="participations">我的参与</el-dropdown-item>
                <el-dropdown-item command="bindEmail">
                  {{ userStore.userInfo?.email ? '更换绑定邮箱' : '绑定邮箱' }}
                </el-dropdown-item>
                <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>
      <el-main class="layout__main">
        <!-- 内容区：业务页面出口 -->
        <RouterView />
      </el-main>
    </el-container>
  </el-container>

  <!-- 消息中心抽屉：展示未读消息，点击跳转对应业务模块 -->
  <el-drawer v-model="drawerVisible" title="消息中心" size="420px">
    <div class="msg__toolbar">
      <span>未读 {{ unreadCount }} 条</span>
      <el-button link type="primary" :disabled="unreadCount === 0" @click="onReadAll">全部已读</el-button>
    </div>
    <div v-loading="messagesLoading">
      <el-empty v-if="!messages.length" description="暂无消息" />
      <div
        v-for="msg in messages"
        :key="msg.id"
        class="msg__item"
        :class="{ 'msg__item--unread': msg.readStatus === 0 }"
        @click="onClickMessage(msg)"
      >
        <div class="msg__title">
          <div class="msg__title-left">
            <el-tag size="small" effect="plain">{{ msg.typeLabel || '系统通知' }}</el-tag>
            <el-badge v-if="msg.readStatus === 0" is-dot>
              <span>{{ msg.title }}</span>
            </el-badge>
            <span v-else>{{ msg.title }}</span>
          </div>
          <span class="msg__time">{{ formatDate(msg.createTime) }}</span>
        </div>
        <div class="msg__content">{{ msg.content }}</div>
      </div>
    </div>
  </el-drawer>

  <!-- 绑定邮箱弹窗：未绑定邮箱时自动弹出，可选择稍后再说 -->
  <el-dialog v-model="bindVisible" title="绑定邮箱" width="440px">
    <p class="bind__tip">绑定邮箱后，下次可直接用邮箱验证码登录。也可以点「稍后再说」跳过。</p>
    <el-form :model="bindForm" label-width="72px" @keyup.enter="onSubmitBind">
      <el-form-item label="邮箱">
        <el-input v-model="bindForm.email" placeholder="请输入要绑定的邮箱" />
      </el-form-item>
      <el-form-item label="验证码">
        <div class="bind__code">
          <el-input v-model="bindForm.code" placeholder="请输入6位验证码" />
          <el-button type="primary" plain :disabled="bindCountdown > 0" @click="onSendBindCode">
            {{ bindCountdown > 0 ? `${bindCountdown}s` : '获取验证码' }}
          </el-button>
        </div>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="bindVisible = false">稍后再说</el-button>
      <el-button type="primary" :loading="bindLoading" @click="onSubmitBind">绑定</el-button>
    </template>
  </el-dialog>
</template>

<style scoped lang="scss">
/* 布局骨架：左侧菜单固定宽度，右侧内容自适应 */
.layout {
  height: 100%;

  &__aside {
    background-color: var(--el-bg-color);
    border-right: 1px solid var(--app-color-border);
  }

  &__logo {
    height: var(--app-header-height);
    line-height: var(--app-header-height);
    padding-left: 20px;
    font-size: 16px;
    font-weight: 600;
    color: var(--el-text-color-primary);
    letter-spacing: 1px;
    border-bottom: 1px solid var(--app-color-border);
  }

  :deep(.el-menu) {
    border-right: none;
  }

  :deep(.el-menu-item),
  :deep(.el-sub-menu__title) {
    height: 46px;
    line-height: 46px;
    margin: 4px 8px;
    border-radius: 6px;
  }

  :deep(.el-menu-item.is-active) {
    background-color: var(--el-color-primary-light-9);
    font-weight: 500;
  }

  :deep(.el-menu-item:hover),
  :deep(.el-sub-menu__title:hover) {
    background-color: var(--app-color-fill);
  }

  &__header {
    height: var(--app-header-height);
    line-height: var(--app-header-height);
    background-color: var(--el-bg-color);
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    border-bottom: 1px solid var(--app-color-border);
    color: var(--el-text-color-primary);
  }

  &__header-left {
    display: flex;
    align-items: center;
    gap: 24px;
    min-width: 0;
  }

  &__page-title {
    flex: none;
    font-size: 15px;
    font-weight: 500;
  }

  /* 顶栏全局搜索：固定宽度，窄屏下自动收窄 */
  &__search {
    width: 340px;
  }

  &__search-btn {
    cursor: pointer;
    color: var(--app-color-muted);

    &:hover {
      color: var(--el-color-primary);
    }
  }

  @media (max-width: 900px) {
    &__search {
      width: 200px;
    }
  }

  &__right {
    display: flex;
    align-items: center;
    gap: 20px;
  }

  &__bell {
    line-height: 1;
  }

  &__user {
    cursor: pointer;
    color: var(--el-color-primary);
  }

  &__main {
    background-color: var(--el-bg-color-page);
    padding: 16px;
  }
}

/* 消息中心抽屉 */
.msg {
  &__toolbar {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: 12px;
    color: var(--app-color-muted);
    font-size: 13px;
  }

  &__item {
    padding: 12px;
    border-radius: 6px;
    cursor: pointer;
    margin-bottom: 8px;
    background: var(--app-color-fill);

    &--unread {
      background: var(--el-color-primary-light-9);
    }

    &:hover {
      background: var(--el-color-primary-light-8);
    }
  }

  &__title {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    font-weight: 600;
    margin-bottom: 6px;
  }

  &__title-left {
    display: flex;
    align-items: center;
    gap: 6px;
    min-width: 0;

    /* 标题过长时省略，避免把右侧时间挤出容器 */
    > span,
    :deep(.el-badge) {
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
  }

  &__time {
    color: var(--app-color-weak);
    font-size: var(--app-font-caption);
    font-weight: 400;
  }

  &__content {
    color: var(--el-text-color-regular);
    font-size: 13px;
    white-space: pre-wrap;
    line-height: 1.6;
  }
}

/* 绑定邮箱弹窗 */
.bind {
  &__tip {
    margin: 0 0 16px;
    font-size: 13px;
    line-height: 1.6;
    color: var(--app-color-muted);
  }

  &__code {
    display: flex;
    gap: 10px;
    width: 100%;

    .el-input {
      flex: 1;
    }
  }
}
</style>
