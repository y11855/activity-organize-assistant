<!-- 全局搜索结果页：按模块分组展示活动/问卷/任务/提醒的命中项 -->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { globalSearch } from '@/api/search'
import type { GlobalSearchGroupVO, GlobalSearchItemVO } from '@/types'

const route = useRoute()
const router = useRouter()

/** 搜索历史在 localStorage 中的键与最多保留条数 */
const HISTORY_KEY = 'activity-assistant:search-history'
const HISTORY_LIMIT = 8
/** 单模块每页条数 */
const PAGE_SIZE = 10
/** 支持的模块编码：与后端 GlobalSearchService 中的 MODULES 保持一致 */
const SEARCH_TYPES = ['activity', 'questionnaire', 'task', 'reminder']

/** 输入框关键词，与地址栏中的 keyword 保持同步 */
const keyword = ref('')
/** 最近一次真正发起检索的关键词：为空表示还没搜索过 */
const searchedKeyword = ref('')
/** 当前模块筛选与页码 */
const activeType = ref('all')
const currentPage = ref(1)
const loading = ref(false)
const groups = ref<GlobalSearchGroupVO[]>([])
const total = ref(0)
const counts = ref<Record<string, number>>({})
const history = ref<string[]>([])

/** 各模块图标：与侧边菜单的图标语义保持一致 */
const groupIcons: Record<string, string> = {
  activity: 'Calendar',
  questionnaire: 'Tickets',
  task: 'List',
  reminder: 'Bell'
}

/** 标签页总数：各模块命中数之和 */
const allCount = computed(() => Object.values(counts.value).reduce((sum, count) => sum + count, 0))

/** 标签页数据：全部 + 四个业务模块；无权限的模块后端不会返回 count，前端直接隐藏 */
const typeTabs = computed(() => {
  const tabs = [
    { key: 'all', label: '全部', count: allCount.value },
    { key: 'activity', label: '活动', count: counts.value.activity ?? 0 },
    { key: 'questionnaire', label: '报名问卷', count: counts.value.questionnaire ?? 0 },
    { key: 'task', label: '任务分工', count: counts.value.task ?? 0 },
    { key: 'reminder', label: '定时提醒', count: counts.value.reminder ?? 0 }
  ]
  return tabs.filter(
    (tab) => tab.key === 'all' || Object.prototype.hasOwnProperty.call(counts.value, tab.key)
  )
})

/** 检索完成且没有任何命中时展示空状态 */
const isEmpty = computed(
  () => !loading.value && searchedKeyword.value !== '' && total.value === 0
)

/** 单模块模式下才展示分页；全部模式是分组预览 */
const showPagination = computed(() => activeType.value !== 'all' && total.value > PAGE_SIZE)

/** 读取本地搜索历史，解析失败时按空历史处理 */
function loadHistory() {
  try {
    const raw = localStorage.getItem(HISTORY_KEY)
    const parsed = raw ? JSON.parse(raw) : []
    history.value = Array.isArray(parsed)
      ? parsed.filter((item): item is string => typeof item === 'string').slice(0, HISTORY_LIMIT)
      : []
  } catch {
    history.value = []
  }
}

/** 记录一次搜索：去重后放到最前，最多保留 HISTORY_LIMIT 条 */
function remember(keywordValue: string) {
  const next = [keywordValue, ...history.value.filter((item) => item !== keywordValue)].slice(
    0,
    HISTORY_LIMIT
  )
  history.value = next
  try {
    localStorage.setItem(HISTORY_KEY, JSON.stringify(next))
  } catch {
    // 隐私模式等场景 localStorage 不可用，忽略即可，不影响搜索
  }
}

/** 清空搜索历史 */
function clearHistory() {
  history.value = []
  try {
    localStorage.removeItem(HISTORY_KEY)
  } catch {
    // 忽略存储异常
  }
}

/** 从路由参数中取字符串 */
function queryString(value: unknown): string {
  return typeof value === 'string' ? value : ''
}

/** 归一化模块编码，非法值按 all 处理 */
function normalizeType(value: unknown): string {
  const type = String(value ?? '')
  return SEARCH_TYPES.includes(type) ? type : 'all'
}

/** 归一化页码 */
function queryPage(value: unknown): number {
  const page = Number(value)
  return Number.isFinite(page) && page >= 1 ? Math.floor(page) : 1
}

/** 请求序号：快速切换关键词/标签时丢弃过期响应，避免旧结果覆盖新结果 */
let requestSeq = 0

/** 执行检索：空关键词直接清空结果，不发无意义请求 */
async function load() {
  const seq = ++requestSeq
  const keywordValue = queryString(route.query.keyword).trim()
  const type = normalizeType(route.query.type)
  const page = queryPage(route.query.page)

  keyword.value = keywordValue
  searchedKeyword.value = keywordValue
  activeType.value = type
  currentPage.value = page

  if (!keywordValue) {
    loading.value = false
    groups.value = []
    total.value = 0
    counts.value = {}
    return
  }

  loading.value = true
  try {
    const res = await globalSearch({
      keyword: keywordValue,
      type,
      page,
      size: PAGE_SIZE
    })
    // 已有更新的请求发出，丢弃本次过期响应
    if (seq !== requestSeq) {
      return
    }
    groups.value = res.groups ?? []
    total.value = res.total ?? 0
    counts.value = res.counts ?? {}
    remember(keywordValue)
  } finally {
    if (seq === requestSeq) {
      loading.value = false
    }
  }
}

/** 按「关键词 + 模块 + 页码」跳转，地址栏即搜索状态 */
function pushSearch(keywordValue: string, type = 'all', page = 1) {
  const query: Record<string, string> = { keyword: keywordValue }
  if (type !== 'all') {
    query.type = type
  }
  if (page > 1) {
    query.page = String(page)
  }
  router.push({ name: 'global-search', query })
}

/** 提交搜索：始终回到「全部」标签第 1 页 */
function onSearch() {
  const keywordValue = keyword.value.trim()
  if (!keywordValue) {
    ElMessage.warning('请输入搜索关键词')
    return
  }
  pushSearch(keywordValue)
}

/** 点击历史关键词：填入输入框并立即检索 */
function searchFromHistory(keywordValue: string) {
  keyword.value = keywordValue
  pushSearch(keywordValue)
}

/** 切换模块标签：回到第 1 页 */
function onTabChange(type: string) {
  if (type === activeType.value) {
    return
  }
  pushSearch(searchedKeyword.value, type, 1)
}

/** 单模块翻页 */
function onPageChange(page: number) {
  pushSearch(searchedKeyword.value, activeType.value, page)
}

/** 全部模式下从分组预览进入该模块的完整分页列表 */
function viewAll(group: GlobalSearchGroupVO) {
  pushSearch(searchedKeyword.value, group.type, 1)
}

/**
 * 关键词高亮拆分：返回「普通片段 / 命中片段」数组，由模板逐段渲染。
 * 不使用 v-html，搜索结果来自数据库，避免把用户输入当 HTML 执行。
 */
function highlightParts(text?: string): { text: string; hit: boolean }[] {
  const source = text ?? ''
  const keywordValue = searchedKeyword.value
  if (!keywordValue) {
    return [{ text: source, hit: false }]
  }
  const lowerSource = source.toLowerCase()
  const lowerKeyword = keywordValue.toLowerCase()
  const parts: { text: string; hit: boolean }[] = []
  let cursor = 0
  let index = lowerSource.indexOf(lowerKeyword)
  while (index >= 0) {
    if (index > cursor) {
      parts.push({ text: source.slice(cursor, index), hit: false })
    }
    parts.push({ text: source.slice(index, index + keywordValue.length), hit: true })
    cursor = index + keywordValue.length
    index = lowerSource.indexOf(lowerKeyword, cursor)
  }
  if (cursor < source.length) {
    parts.push({ text: source.slice(cursor), hit: false })
  }
  return parts
}

/** 点击结果：目标路径由后端按业务类型拼好，前端只负责跳转 */
function openItem(item: GlobalSearchItemVO) {
  router.push(item.route)
}

/** 地址栏关键词/模块/页码变化（顶栏搜索、前进后退、标签切换）时自动刷新 */
watch(
  () => [route.query.keyword, route.query.type, route.query.page],
  load,
  { immediate: true }
)

loadHistory()
</script>

<template>
  <div class="search-page">
    <!-- 搜索区：大号输入框、最近搜索与提交按钮 -->
    <el-card class="search-page__hero" shadow="never">
      <div class="search-page__title">
        <el-icon :size="22"><Search /></el-icon>
        <span>全局搜索</span>
      </div>
      <p class="search-page__desc">
        一次检索活动、报名问卷、任务分工与定时提醒，只展示你有权查看的内容。
      </p>
      <el-input
        v-model="keyword"
        size="large"
        clearable
        placeholder="输入活动名称、问卷标题、任务或提醒关键词"
        @keyup.enter="onSearch"
      >
        <template #prefix>
          <el-icon><Search /></el-icon>
        </template>
        <template #append>
          <el-button type="primary" :loading="loading" @click="onSearch">搜索</el-button>
        </template>
      </el-input>

      <!-- 最近搜索：本地保存，点击即可重新检索 -->
      <div v-if="history.length" class="search-page__history">
        <span class="search-page__history-label">最近搜索</span>
        <el-tag
          v-for="item in history"
          :key="item"
          class="search-page__history-item"
          effect="plain"
          @click="searchFromHistory(item)"
        >
          {{ item }}
        </el-tag>
        <el-button link type="info" size="small" @click="clearHistory">清空</el-button>
      </div>
    </el-card>

    <!-- 模块标签：全部模式展示分组预览，单模块模式展示分页列表 -->
    <div v-if="searchedKeyword" class="search-tabs">
      <button
        v-for="tab in typeTabs"
        :key="tab.key"
        type="button"
        class="search-tabs__item"
        :class="{ 'search-tabs__item--active': activeType === tab.key }"
        @click="onTabChange(tab.key)"
      >
        <span>{{ tab.label }}</span>
        <span v-if="tab.count" class="search-tabs__count">{{ tab.count }}</span>
      </button>
    </div>

    <!-- 结果区：加载遮罩覆盖，未搜索/空结果/分组列表三种状态 -->
    <div v-loading="loading" class="search-page__body">
      <el-empty v-if="!searchedKeyword" description="输入关键词开始搜索" />
      <el-empty
        v-else-if="isEmpty"
        :description="`没有找到与「${searchedKeyword}」相关的内容，换个关键词试试`"
      />
      <template v-else>
        <div class="search-page__summary">
          共找到 <strong>{{ total }}</strong> 条与「<span class="search-page__keyword">{{ searchedKeyword }}</span>」相关的结果
        </div>

        <el-card v-for="group in groups" :key="group.type" class="search-group" shadow="never">
          <template #header>
            <div class="search-group__header">
              <div class="search-group__title">
                <el-icon><component :is="groupIcons[group.type] || 'Search'" /></el-icon>
                <span>{{ group.label }}</span>
                <el-tag size="small" effect="plain">{{ group.total }}</el-tag>
              </div>
              <el-button
                v-if="activeType === 'all' && group.total > group.items.length"
                link
                type="primary"
                @click="viewAll(group)"
              >
                查看全部 {{ group.total }} 条
              </el-button>
            </div>
          </template>

          <div
            v-for="item in group.items"
            :key="`${group.type}-${item.id}`"
            class="search-item"
            @click="openItem(item)"
          >
            <div class="search-item__main">
              <div class="search-item__title">
                <template v-for="(part, index) in highlightParts(item.title)" :key="index">
                  <mark v-if="part.hit">{{ part.text }}</mark>
                  <span v-else>{{ part.text }}</span>
                </template>
              </div>
              <div v-if="item.snippet" class="search-item__snippet">
                <template v-for="(part, index) in highlightParts(item.snippet)" :key="index">
                  <mark v-if="part.hit">{{ part.text }}</mark>
                  <span v-else>{{ part.text }}</span>
                </template>
              </div>
              <div v-if="item.meta" class="search-item__meta">{{ item.meta }}</div>
            </div>
            <el-icon class="search-item__arrow"><ArrowRight /></el-icon>
          </div>
        </el-card>

        <!-- 单模块分页 -->
        <div v-if="showPagination" class="search-page__pagination">
          <el-pagination
            :current-page="currentPage"
            :page-size="PAGE_SIZE"
            :total="total"
            layout="total, prev, pager, next"
            @current-change="onPageChange"
          />
        </div>
      </template>
    </div>
  </div>
</template>

<style scoped lang="scss">
/* 结果页整体收窄，长列表更易读 */
.search-page {
  max-width: 980px;
  margin: 0 auto;

  &__hero {
    margin-bottom: 16px;
  }

  &__title {
    display: flex;
    align-items: center;
    gap: 8px;
    font-size: 18px;
    font-weight: 600;
    color: var(--el-text-color-primary);
  }

  &__desc {
    margin: 8px 0 16px;
    font-size: 13px;
    line-height: 1.6;
    color: var(--app-color-muted);
  }

  &__history {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 8px;
    margin-top: 12px;
  }

  &__history-label {
    font-size: 12px;
    color: var(--app-color-muted);
  }

  &__history-item {
    cursor: pointer;
  }

  &__body {
    min-height: 260px;
  }

  &__summary {
    margin-bottom: 12px;
    font-size: 13px;
    color: var(--app-color-muted);
  }

  &__keyword {
    color: var(--el-color-primary);
    font-weight: 600;
  }

  &__pagination {
    display: flex;
    justify-content: center;
    padding: 8px 0 16px;
  }
}

/* 模块标签：自定义按钮，避免 el-tabs 默认下划线样式与结果区割裂 */
.search-tabs {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 16px;

  &__item {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    padding: 6px 14px;
    border: 1px solid var(--app-color-border);
    border-radius: 16px;
    background: var(--el-bg-color);
    color: var(--el-text-color-regular);
    font-size: 13px;
    cursor: pointer;
    transition: all 0.2s;

    &:hover {
      color: var(--el-color-primary);
      border-color: var(--el-color-primary-light-5);
    }

    &--active {
      color: var(--el-color-primary);
      border-color: var(--el-color-primary);
      background: var(--el-color-primary-light-9);
      font-weight: 500;
    }
  }

  &__count {
    min-width: 18px;
    padding: 0 5px;
    border-radius: 9px;
    background: var(--app-color-fill);
    color: var(--app-color-muted);
    font-size: 11px;
    line-height: 18px;
    text-align: center;
  }
}

/* 单个模块分组卡片 */
.search-group {
  margin-bottom: 16px;

  &__header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
  }

  &__title {
    display: flex;
    align-items: center;
    gap: 8px;
    font-weight: 600;
    color: var(--el-text-color-primary);
  }
}

/* 单条结果：整行可点击，hover 时给出背景反馈 */
.search-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px;
  border-radius: 6px;
  cursor: pointer;
  transition: background-color 0.2s;

  &:hover {
    background: var(--app-color-fill);
  }

  &__main {
    flex: 1;
    min-width: 0;
  }

  &__title {
    margin-bottom: 4px;
    font-weight: 500;
    color: var(--el-text-color-primary);
  }

  &__snippet {
    margin-bottom: 4px;
    font-size: 13px;
    line-height: 1.6;
    color: var(--el-text-color-regular);
    word-break: break-all;
  }

  &__meta {
    font-size: 12px;
    color: var(--app-color-muted);
  }

  &__arrow {
    flex: none;
    color: var(--app-color-weak);
  }

  /* 关键词高亮：与 Element Plus 警告色保持一致 */
  mark {
    padding: 0 1px;
    border-radius: 2px;
    color: inherit;
    background: var(--el-color-warning-light-7);
  }
}
</style>
