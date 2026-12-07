<!-- 全局搜索结果页：按模块分组展示活动/问卷/任务/提醒的命中项 -->
<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { globalSearch } from '@/api/search'
import type { GlobalSearchGroupVO, GlobalSearchItemVO } from '@/types'

const route = useRoute()
const router = useRouter()

/** 输入框中的关键词，与地址栏中的 keyword 保持同步 */
const keyword = ref('')
/** 最近一次真正发起检索的关键词：为空表示还没搜索过 */
const searchedKeyword = ref('')
const loading = ref(false)
const groups = ref<GlobalSearchGroupVO[]>([])
const total = ref(0)

/** 模块编码与图标的映射：与侧边菜单的图标语义保持一致 */
const groupIcons: Record<string, string> = {
  activity: 'Calendar',
  questionnaire: 'Tickets',
  task: 'List',
  reminder: 'Bell'
}

/** 检索完成且没有任何命中时展示空状态 */
const isEmpty = computed(() => !loading.value && searchedKeyword.value !== '' && total.value === 0)

/** 执行检索：空关键词直接清空结果，不发无意义请求 */
async function load(keywordValue: string) {
  const kw = keywordValue.trim()
  searchedKeyword.value = kw
  if (!kw) {
    groups.value = []
    total.value = 0
    return
  }
  loading.value = true
  try {
    const res = await globalSearch({ keyword: kw, limit: 5 })
    groups.value = res.groups ?? []
    total.value = res.total ?? 0
  } finally {
    loading.value = false
  }
}

/** 提交搜索：把关键词写入地址栏，刷新或分享链接后仍能还原结果 */
function onSearch() {
  const kw = keyword.value.trim()
  if (!kw) {
    ElMessage.warning('请输入搜索关键词')
    return
  }
  if (kw === searchedKeyword.value) {
    // 关键词没变时直接重试，避免重复 push 相同路由
    load(kw)
    return
  }
  router.push({ name: 'global-search', query: { keyword: kw } })
}

/**
 * 关键词高亮拆分：返回「普通片段 / 命中片段」数组，由模板逐段渲染。
 * 不使用 v-html，搜索结果来自数据库，避免把用户输入当 HTML 执行。
 */
function highlightParts(text?: string): { text: string; hit: boolean }[] {
  const source = text ?? ''
  const kw = searchedKeyword.value
  if (!kw) {
    return [{ text: source, hit: false }]
  }
  const lowerSource = source.toLowerCase()
  const lowerKeyword = kw.toLowerCase()
  const parts: { text: string; hit: boolean }[] = []
  let cursor = 0
  let index = lowerSource.indexOf(lowerKeyword)
  while (index >= 0) {
    if (index > cursor) {
      parts.push({ text: source.slice(cursor, index), hit: false })
    }
    parts.push({ text: source.slice(index, index + kw.length), hit: true })
    cursor = index + kw.length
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

/** 地址栏关键词变化（顶栏再次搜索、前进/后退）时自动刷新结果 */
watch(
  () => route.query.keyword,
  (value) => {
    const kw = typeof value === 'string' ? value : ''
    keyword.value = kw
    if (route.name === 'global-search') {
      load(kw)
    }
  },
  { immediate: true }
)
</script>

<template>
  <div class="search-page">
    <!-- 搜索区：大号输入框，回车或点击按钮提交 -->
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
    </el-card>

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
              </div>
              <el-tag size="small" effect="plain">{{ group.items.length }}</el-tag>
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
}

/* 单个模块分组卡片 */
.search-group {
  margin-bottom: 16px;

  &__header {
    display: flex;
    align-items: center;
    justify-content: space-between;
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
