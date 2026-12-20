<!-- 问卷列表页：全部已发布 / 为你推荐 / 我报名的 / 我点赞的 / 我发布的 -->
<script setup lang="ts">
import { ref, reactive, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  listMyQuestionnaires,
  listPublishedQuestionnaires,
  listRegisteredQuestionnaires,
  listLikedQuestionnaires,
  listRecommendedQuestionnaires,
  updateQuestionnaire,
  publishQuestionnaire,
  closeQuestionnaire,
  likeQuestionnaire,
  unlikeQuestionnaire
} from '@/api/questionnaire'
import { uploadFile } from '@/api/file'
import { searchActivities } from '@/api/activity'
import type { QuestionnaireVO, ActivitySearchVO } from '@/types'
import { debounce, formatDate } from '@/utils'

/** 标签页标识：全部、推荐、已报名、已点赞、我发布的 */
type TabKey = 'all' | 'recommend' | 'registered' | 'liked' | 'mine'

/** 单个标签页的列表数据与分页状态 */
interface TabState {
  list: QuestionnaireVO[]
  page: number
  total: number
  loading: boolean
  loaded: boolean
}

/** 标签页配置：标识、名称与空状态文案 */
const TABS: { key: TabKey; label: string; empty: string }[] = [
  { key: 'all', label: '全部已发布', empty: '暂无已发布的报名问卷' },
  { key: 'recommend', label: '为你推荐', empty: '暂无推荐，先去浏览并点赞感兴趣的活动吧' },
  { key: 'registered', label: '我报名的', empty: '你还没有报名任何活动' },
  { key: 'liked', label: '我点赞的', empty: '你还没有点赞任何问卷' },
  { key: 'mine', label: '我发布的', empty: '暂无问卷，请先在活动详情中生成报名问卷' }
]

/** 各标签页对应的列表请求方法（「我报名的」额外支持按问卷类型筛选） */
const LOADERS: Record<
  TabKey,
  (params: { page: number; size: number; type?: number }) => Promise<{ records: QuestionnaireVO[]; total: number }>
> = {
  all: listPublishedQuestionnaires,
  recommend: listRecommendedQuestionnaires,
  registered: listRegisteredQuestionnaires,
  liked: listLikedQuestionnaires,
  mine: listMyQuestionnaires
}

/** 路由实例：卡片与按钮跳转报名页 */
const router = useRouter()
// 卡片列表默认每页 20 条，避免少量数据就翻页；用户仍可切换 10 / 20 / 40
const size = ref(20)
/** 当前激活的标签页 */
const activeTab = ref<TabKey>('all')
/** 「我报名的」筛选类型：1报名问卷 2反馈问卷 */
const registeredType = ref<1 | 2>(1)
/** 「我发布的」筛选类型：1报名问卷 2反馈问卷 */
const mineType = ref<1 | 2>(1)
/** 当前标签页的类型筛选值：仅「我报名的」「我发布的」使用 */
const activeTypeFilter = computed({
  get: () => (activeTab.value === 'mine' ? mineType.value : registeredType.value),
  set: (value: 1 | 2) => {
    if (activeTab.value === 'mine') {
      mineType.value = value
    } else {
      registeredType.value = value
    }
  }
})

/** 每个 tab 独立维护列表与分页，切换 tab 时不互相覆盖 */
const tabStates = reactive<Record<TabKey, TabState>>({
  all: { list: [], page: 1, total: 0, loading: false, loaded: false },
  recommend: { list: [], page: 1, total: 0, loading: false, loaded: false },
  registered: { list: [], page: 1, total: 0, loading: false, loaded: false },
  liked: { list: [], page: 1, total: 0, loading: false, loaded: false },
  mine: { list: [], page: 1, total: 0, loading: false, loaded: false }
})

/** 当前标签页的状态与配置 */
const current = computed(() => tabStates[activeTab.value])
const currentTab = computed(() => TABS.find((tab) => tab.key === activeTab.value) as (typeof TABS)[number])
/** 空状态文案：「我报名的」「我发布的」按筛选类型区分报名与反馈 */
const emptyText = computed(() => {
  if (activeTab.value === 'registered') {
    return registeredType.value === 2 ? '你还没有填写过反馈问卷' : '你还没有报名任何活动'
  }
  if (activeTab.value === 'mine') {
    return mineType.value === 2 ? '暂无反馈问卷，活动结束后会自动生成' : '暂无问卷，请先在活动详情中生成报名问卷'
  }
  return currentTab.value.empty
})

/** 按标签页加载对应列表并同步总数，成功后标记已加载 */
async function loadTab(key: TabKey) {
  const state = tabStates[key]
  state.loading = true
  try {
    // 「我报名的」「我发布的」按筛选类型查询，其余标签页不受影响
    const type = key === 'registered' ? registeredType.value : key === 'mine' ? mineType.value : undefined
    const res = await LOADERS[key]({ page: state.page, size: size.value, type })
    state.list = res.records
    state.total = res.total
    state.loaded = true
  } finally {
    state.loading = false
  }
}

/** 首次切换到某个 tab 时才请求，避免一次加载全部数据 */
function onTabChange(value: string | number | boolean | undefined) {
  const key = value as TabKey
  if (key && !tabStates[key].loaded) {
    loadTab(key)
  }
}

/** 页码或每页条数变化后重新加载当前 Tab */
function onPageChange(page: number) {
  current.value.page = page
  loadTab(activeTab.value)
}

/** 切换当前标签页的问卷类型筛选：清空分页状态后按新类型重新加载 */
function onTypeFilterChange() {
  const key: TabKey = activeTab.value === 'mine' ? 'mine' : 'registered'
  const state = tabStates[key]
  state.list = []
  state.page = 1
  state.total = 0
  state.loaded = false
  loadTab(key)
}

// ===== 全文搜索：后端走 Elasticsearch 检索活动名称/介绍/地点/标签 =====
const keyword = ref('')
/** 已提交的关键词：为空表示不在搜索态，展示原来的 Tab 列表 */
const searchedKeyword = ref('')
const searching = ref(false)
const searchList = ref<ActivitySearchVO[]>([])
const searchPage = ref(1)
const searchTotal = ref(0)
/** 每个搜索结果页对应的 search_after 游标；第 N 页使用第 N-1 页返回的游标 */
const searchCursors = ref<Record<number, string>>({})
/** 上一次搜索使用的每页条数，用于识别 page-size 变化后清空游标 */
const lastSearchSize = ref(size.value)
const searchMode = computed(() => searchedKeyword.value !== '')

/** 按已提交的关键词执行检索，关键词为空时不会进入搜索态 */
async function loadSearch() {
  searching.value = true
  try {
    // 按页码顺序翻页时使用 search_after 游标；跳页没有游标则回退 page 分页
    const cursor = searchPage.value > 1 ? searchCursors.value[searchPage.value] : undefined
    const res = await searchActivities({
      keyword: searchedKeyword.value,
      page: searchPage.value,
      size: size.value,
      ...(cursor ? { searchAfter: cursor } : {})
    })
    searchList.value = res.records
    searchTotal.value = res.total
    lastSearchSize.value = size.value
    if (res.searchAfter) {
      searchCursors.value[searchPage.value + 1] = res.searchAfter
    }
  } finally {
    searching.value = false
  }
}

/** 提交搜索：空关键词视为清除搜索 */
function runSearch() {
  const kw = keyword.value.trim()
  if (!kw) {
    exitSearch()
    return
  }
  searchedKeyword.value = kw
  searchPage.value = 1
  searchCursors.value = {}
  loadSearch()
}

/** 退出搜索态：清空关键词与搜索结果，回到标签页列表 */
function exitSearch() {
  keyword.value = ''
  searchedKeyword.value = ''
  searchList.value = []
  searchTotal.value = 0
  searchCursors.value = {}
}

/** 搜索结果翻页 */
function onSearchPageChange(page: number) {
  // 每页条数变化后旧游标失效，重新从第 1 页开始
  if (lastSearchSize.value !== size.value) {
    searchCursors.value = {}
  }
  searchPage.value = page
  loadSearch()
}

/** 从搜索结果进入报名页：活动未开放问卷时给出提示 */
function goFillFromSearch(item: ActivitySearchVO) {
  if (!item.questionnaireId) {
    ElMessage.info('该活动暂未开放报名问卷')
    return
  }
  router.push(`/questionnaires/${item.questionnaireId}/fill`)
}

/** 编辑问卷弹窗状态：显隐、保存中、封面上传中与表单数据 */
const dialogVisible = ref(false)
const saving = ref(false)
const uploading = ref(false)
const form = ref({ id: '', title: '', description: '', coverImage: '' })

/** 问卷状态文案与对应标签颜色 */
const statusMap: Record<number, string> = { 0: '未发布', 1: '已发布', 2: '已截止' }
const statusType: Record<number, 'info' | 'success' | 'danger'> = { 0: 'info', 1: 'success', 2: 'danger' }

/** 打开编辑弹窗并回填当前问卷信息 */
function onEdit(row: QuestionnaireVO) {
  form.value = {
    id: row.id,
    title: row.title,
    description: row.description ?? '',
    coverImage: row.coverImage ?? ''
  }
  dialogVisible.value = true
}

/** 前端校验 + 上传封面：格式 JPG/PNG/WebP，大小 ≤5MB */
async function onFileChange(file: { raw?: File }) {
  const raw = file.raw
  if (!raw) return
  const ext = raw.name.includes('.') ? raw.name.split('.').pop()!.toLowerCase() : ''
  if (!['jpg', 'jpeg', 'png', 'webp'].includes(ext)) {
    ElMessage.error('仅支持 JPG、PNG、WebP 格式的图片')
    return
  }
  if (raw.size > 5 * 1024 * 1024) {
    ElMessage.error(`图片大小不能超过 5MB，当前图片 ${(raw.size / 1024 / 1024).toFixed(1)}MB`)
    return
  }
  uploading.value = true
  const previous = form.value.coverImage
  try {
    const res = await uploadFile(raw)
    form.value.coverImage = res.url
    // 上传成功后立即落库，无需再点「保存」
    await persistCover()
    ElMessage.success('封面上传成功')
  } catch {
    // 失败则回滚本地预览，保持与数据库一致（错误提示已在拦截器统一弹出）
    form.value.coverImage = previous
  } finally {
    uploading.value = false
  }
}

/** 把封面（连同当前标题、描述）立即写入数据库 */
async function persistCover() {
  await updateQuestionnaire(form.value.id, {
    title: form.value.title,
    description: form.value.description,
    coverImage: form.value.coverImage
  })
  loadTab('mine')
}

/** 删除封面：清空后立即落库，失败回滚 */
const onRemoveCover = debounce(async () => {
  const previous = form.value.coverImage
  form.value.coverImage = ''
  try {
    await persistCover()
    ElMessage.success('封面已删除')
  } catch {
    form.value.coverImage = previous
  }
}, 300)

/** 保存编辑：校验标题后提交，成功后关闭弹窗并刷新「我发布的」列表 */
const onSave = debounce(async () => {
  if (saving.value) return
  if (!form.value.title.trim()) {
    ElMessage.warning('请输入问卷标题')
    return
  }

  saving.value = true
  try {
    await updateQuestionnaire(form.value.id, {
      title: form.value.title,
      description: form.value.description,
      coverImage: form.value.coverImage
    })
    ElMessage.success('问卷已保存')
    dialogVisible.value = false
    loadTab('mine')
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    saving.value = false
  }
}, 500)

/** 发布问卷并刷新「我发布的」列表 */
const onPublish = debounce(async (row: QuestionnaireVO) => {
  if (current.value.loading) return
  await publishQuestionnaire(row.id)
  ElMessage.success('问卷已发布')
  loadTab('mine')
}, 500)

/** 截止问卷：二次确认后关闭问卷并刷新列表 */
const onClose = debounce(async (row: QuestionnaireVO) => {
  if (current.value.loading) return
  await ElMessageBox.confirm('确定截止该问卷吗？截止后将无法提交答卷。', '提示', { type: 'warning' })
  await closeQuestionnaire(row.id)
  ElMessage.success('问卷已截止')
  loadTab('mine')
}, 500)

/** 点赞 / 取消点赞，乐观更新卡片上的点赞数与状态 */
async function toggleLike(q: QuestionnaireVO) {
  try {
    if (q.liked) {
      await unlikeQuestionnaire(q.id)
      q.liked = false
      q.likeCount = Math.max((q.likeCount ?? 1) - 1, 0)
      // 「我点赞的」列表取消点赞后立即移除该卡片
      if (activeTab.value === 'liked') {
        current.value.list = current.value.list.filter((item) => item.id !== q.id)
        current.value.total = Math.max(current.value.total - 1, 0)
      }
    } else {
      await likeQuestionnaire(q.id)
      q.liked = true
      q.likeCount = (q.likeCount ?? 0) + 1
    }
  } catch {
    // 错误提示已在拦截器统一弹出
  }
}

/** 首次挂载时加载「全部已发布」标签页 */
onMounted(() => {
  loadTab('all')
})
</script>

<template>
  <!-- 与活动、任务等列表页一致：内容统一放在卡片容器内 -->
  <el-card v-loading="current.loading">
    <!-- 工具栏：标签页切换、推荐说明与全文搜索 -->
    <div class="qn-toolbar">
      <el-radio-group v-model="activeTab" :disabled="searchMode" @change="onTabChange">
        <el-radio-button v-for="tab in TABS" :key="tab.key" :value="tab.key">{{ tab.label }}</el-radio-button>
      </el-radio-group>
      <span v-if="activeTab === 'recommend' && !searchMode" class="qn-toolbar__tip">
        「为你推荐」依据你的浏览时长与点赞行为实时计算
      </span>
      <!-- 「我报名的」「我发布的」筛选：切换报名问卷与反馈问卷 -->
      <el-select
        v-if="(activeTab === 'registered' || activeTab === 'mine') && !searchMode"
        v-model="activeTypeFilter"
        class="qn-toolbar__filter"
        @change="onTypeFilterChange"
      >
        <el-option :value="1" label="报名问卷" />
        <el-option :value="2" label="反馈问卷" />
      </el-select>
      <div class="qn-toolbar__search">
        <el-input
          v-model="keyword"
          clearable
          placeholder="搜索活动名称、介绍、地点"
          @keyup.enter="runSearch"
          @clear="exitSearch"
        >
          <template #prefix>
            <el-icon><Search /></el-icon>
          </template>
        </el-input>
        <el-button type="primary" :loading="searching" @click="runSearch">搜索</el-button>
      </div>
    </div>

    <!-- 搜索结果：以活动为主体，活动名称是卡片主标题 -->
    <div v-if="searchMode" v-loading="searching">
      <div class="qn-search-bar">
        <span>「{{ searchedKeyword }}」的活动搜索结果，共 {{ searchTotal }} 条</span>
        <el-button link type="primary" @click="exitSearch">清除搜索</el-button>
      </div>
      <!-- 无匹配结果时展示空状态提示 -->
      <el-empty v-if="!searchList.length && !searching" description="没有找到匹配的活动，换个关键词试试" />
      <div v-else class="qn-grid">
        <el-card v-for="item in searchList" :key="item.id" class="qn-card" shadow="hover">
          <div class="qn-card__cover" @click="goFillFromSearch(item)">
            <el-image v-if="item.coverImage" :src="item.coverImage" fit="cover" class="qn-card__img" />
            <div v-else class="qn-card__placeholder">
              <el-icon :size="40"><Picture /></el-icon>
              <span>暂无封面</span>
            </div>
          </div>
          <div class="qn-card__body">
            <div class="qn-card__title">
              <span class="qn-card__name qn-card__name--activity">{{ item.title }}</span>
              <el-tag v-if="item.tagName" size="small" effect="plain">{{ item.tagName }}</el-tag>
            </div>
            <div v-if="item.startTime || item.endTime" class="qn-card__meta">
              {{ item.startTime ? formatDate(item.startTime) : '-' }} ~
              {{ item.endTime ? formatDate(item.endTime) : '-' }}
            </div>
            <div v-if="item.location" class="qn-card__meta">地点：{{ item.location }}</div>
            <p v-if="item.introduction" class="qn-card__intro">{{ item.introduction }}</p>
            <div class="qn-card__actions">
              <el-button v-if="item.questionnaireId" link type="primary" @click="goFillFromSearch(item)">
                去报名
              </el-button>
              <span v-else class="text-muted">该活动暂未开放报名</span>
            </div>
          </div>
        </el-card>
      </div>
      <!-- 搜索结果分页 -->
      <div v-if="searchTotal > 0" class="list-pagination">
        <el-pagination
          v-model:current-page="searchPage"
          v-model:page-size="size"
          :total="searchTotal"
          :page-sizes="[10, 20, 40]"
          layout="total, sizes, prev, pager, next"
          @change="onSearchPageChange"
        />
      </div>
    </div>

    <template v-else>
      <!-- 标签页列表：空状态或问卷卡片网格 -->
      <el-empty v-if="!current.list.length" :description="emptyText" />

      <!-- 问卷卡片网格：封面、活动名称、状态与操作按钮 -->
      <div v-else class="qn-grid">
        <el-card v-for="q in current.list" :key="q.id" class="qn-card" shadow="hover">
          <div class="qn-card__cover" @click="router.push(`/questionnaires/${q.id}/fill`)">
            <el-image v-if="q.coverImage" :src="q.coverImage" fit="cover" class="qn-card__img" />
            <div v-else class="qn-card__placeholder">
              <el-icon :size="40"><Picture /></el-icon>
              <span>暂无封面</span>
            </div>
          </div>
          <div class="qn-card__body">
            <!-- 活动名称是卡片主标题：问卷标题对所有活动都叫「活动报名问卷」，无法区分 -->
            <div class="qn-card__title">
              <span class="qn-card__name">{{ q.activityTitle || q.title }}</span>
              <el-tag :type="statusType[q.status]" size="small">{{ statusMap[q.status] }}</el-tag>
            </div>
            <div class="qn-card__subtitle">{{ q.type === 2 ? '反馈问卷' : '报名问卷' }}：{{ q.title }}</div>
            <div class="qn-card__meta">
              <!-- 活动属性标签：参与者一眼识别活动类型 -->
              <el-tag v-if="q.activityTagName" size="small" effect="plain" class="qn-card__tag">
                {{ q.activityTagName }}
              </el-tag>
              <el-tag v-if="q.registered" size="small" type="success" class="qn-card__tag">
                {{ q.type === 2 ? '已反馈' : '已报名' }}
              </el-tag>
              <span>{{ q.type === 2 ? '反馈人数' : '报名人数' }}：{{ q.responseCount ?? 0 }} · {{ formatDate(q.createTime, 'YYYY-MM-DD') }}</span>
            </div>
            <div class="qn-card__actions">
              <!-- 通用操作：填写报名问卷与点赞 -->
              <el-button link type="primary" @click="router.push(`/questionnaires/${q.id}/fill`)">
                {{ q.type === 2 ? '填写反馈' : '填写' }}
              </el-button>
              <el-button link :type="q.liked ? 'danger' : 'primary'" @click="toggleLike(q)">
                {{ q.liked ? '已点赞' : '点赞' }} {{ q.likeCount ?? 0 }}
              </el-button>
              <!-- 仅「我发布的」标签页展示管理与发布操作 -->
              <template v-if="activeTab === 'mine'">
                <el-button link type="primary" @click="onEdit(q)">编辑/封面</el-button>
                <el-button v-if="q.status !== 1" link type="success" @click="onPublish(q)">发布</el-button>
                <el-button v-if="q.status === 1" link type="danger" @click="onClose(q)">截止</el-button>
              </template>
            </div>
          </div>
        </el-card>
      </div>

      <!-- 列表分页：总数大于 0 时展示 -->
      <div v-if="current.total > 0" class="list-pagination">
        <el-pagination
          v-model:current-page="current.page"
          v-model:page-size="size"
          :total="current.total"
          :page-sizes="[10, 20, 40]"
          layout="total, sizes, prev, pager, next"
          @change="onPageChange"
        />
      </div>
    </template>

    <!-- 编辑问卷弹窗：修改标题、描述与封面 -->
    <el-dialog v-model="dialogVisible" title="编辑问卷" width="520px">
      <el-form :model="form" label-width="80px">
        <el-form-item label="问卷标题" required>
          <el-input v-model="form.title" placeholder="请输入问卷标题" />
        </el-form-item>
        <el-form-item label="问卷描述">
          <el-input v-model="form.description" type="textarea" :rows="2" placeholder="请输入问卷描述" />
        </el-form-item>
        <el-form-item label="封面图片">
          <div class="cover-edit">
            <template v-if="form.coverImage">
              <el-image :src="form.coverImage" fit="cover" class="cover-edit__preview" />
              <div class="cover-edit__ops">
                <el-upload
                  :auto-upload="false"
                  :show-file-list="false"
                  accept=".jpg,.jpeg,.png,.webp"
                  :on-change="onFileChange"
                >
                  <el-button :loading="uploading">替换</el-button>
                </el-upload>
                <el-button type="danger" plain @click="onRemoveCover">删除</el-button>
              </div>
            </template>
            <el-upload
              v-else
              drag
              :auto-upload="false"
              :show-file-list="false"
              accept=".jpg,.jpeg,.png,.webp"
              :on-change="onFileChange"
            >
              <el-icon :size="32"><Plus /></el-icon>
              <div>点击或拖拽图片上传</div>
              <div class="cover-edit__tip">支持 JPG / PNG / WebP，单张不超过 5MB</div>
            </el-upload>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="onSave">保存</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<style scoped lang="scss">
/* 工具栏：标签页、推荐说明与右侧搜索框，窄屏自动换行 */
.qn-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 16px;

  &__tip {
    color: var(--app-color-muted);
    font-size: var(--app-font-caption);
  }

  /* 「我报名的」类型筛选：固定宽度，避免切换选项时工具栏抖动 */
  &__filter {
    width: 140px;
  }

  /* 搜索框固定在工具栏右侧，各标签页位置一致 */
  &__search {
    display: flex;
    gap: 8px;
    margin-left: auto;
    width: 320px;
    max-width: 100%;
  }
}

/* 搜索结果提示条：关键词说明与清除按钮两端对齐 */
.qn-search-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
  color: var(--app-color-muted);
  font-size: var(--app-font-caption);
}

/* 卡片网格：按可用宽度自适应列数 */
.qn-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 16px;
}

/* 问卷卡片：封面、信息区与底部操作 */
.qn-card {
  overflow: hidden;

  :deep(.el-card__body) {
    padding: 0;
  }

  &__cover {
    height: 160px;
    cursor: pointer;
    background: var(--app-color-fill);
  }

  &__img {
    width: 100%;
    height: 160px;
    display: block;
  }

  &__placeholder {
    height: 160px;
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    color: var(--app-color-weak);
    gap: 8px;
  }

  &__body {
    padding: 12px 16px;
  }

  &__title {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
    margin-bottom: 4px;
  }

  /* 活动名称：卡片视觉重心，字号与字重高于其他信息 */
  &__name {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
    font-size: var(--app-font-title);
    font-weight: 600;
    color: var(--el-text-color-primary);
  }

  &__name--activity {
    white-space: normal;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
  }

  &__subtitle {
    color: var(--app-color-muted);
    font-size: var(--app-font-caption);
    margin-bottom: 6px;
  }

  &__meta {
    display: flex;
    align-items: center;
    flex-wrap: wrap;
    gap: 6px;
    color: var(--app-color-muted);
    font-size: var(--app-font-caption);
    line-height: 1.8;
  }

  &__intro {
    margin: 6px 0 0;
    color: var(--app-color-muted);
    font-size: var(--app-font-caption);
    line-height: 1.6;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }

  &__tag {
    margin-left: 0;
  }

  &__actions {
    margin-top: 8px;
    display: flex;
    flex-wrap: wrap;
    align-items: center;
  }
}

/* 封面编辑区：预览图、替换/删除按钮与上传提示 */
.cover-edit {
  width: 100%;

  &__preview {
    width: 240px;
    height: 135px;
    border-radius: var(--app-radius-sm);
    display: block;
    margin-bottom: 8px;
  }

  &__ops {
    display: flex;
    gap: 8px;
  }

  &__tip {
    color: var(--app-color-muted);
    font-size: var(--app-font-caption);
  }
}
</style>
