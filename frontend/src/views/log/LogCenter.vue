<!-- 日志中心：概览统计 + 操作/登录/接口/异常/审计日志查询，行展开查看请求与响应明细 -->
<script setup lang="ts">
import { ref, computed, nextTick, onMounted, onUnmounted, watch } from 'vue'
import * as echarts from 'echarts'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  pageLogs,
  getLogOverview,
  listLogModules,
  clearLogs,
  getLogBehavior,
  getLogRecommendation
} from '@/api/log'
import { useUserStore } from '@/stores'
import type {
  LogBehaviorVO,
  LogOverviewVO,
  LogQuery,
  LogRecommendationVO,
  LogType,
  SysLogVO
} from '@/types'
import { debounce, formatDate } from '@/utils'

const userStore = useUserStore()
/** 清空日志属于高危操作，仅 log:manage 可见 */
const canManage = computed(() => userStore.hasPermission('log:manage'))

/** Tab 值：空字符串表示概览；behavior/recommend 为分析型 Tab，不查分页列表 */
type LogTab = '' | LogType | 'behavior' | 'recommend'

/** Tab 定义：前六个是日志列表，后两个是分析与推荐 */
const TABS: { label: string; value: LogTab }[] = [
  { label: '概览', value: '' },
  { label: '操作日志', value: 'operation' },
  { label: '登录日志', value: 'login' },
  { label: '接口调用', value: 'api' },
  { label: '异常日志', value: 'exception' },
  { label: '审计日志', value: 'audit' },
  { label: '行为分析', value: 'behavior' },
  { label: '相关推荐', value: 'recommend' }
]

/** 筛选条件持久化 key：刷新页面、重新进入后恢复上次的选择 */
const FILTER_STORAGE_KEY = 'activity:log-center:filters'
const VALID_TABS = new Set<LogTab>(TABS.map((tab) => tab.value))
const VALID_BEHAVIOR_DAYS = new Set([7, 30, 90])

/** 需要记忆的筛选项：Tab、模块、关键字、日期范围、分析天数、推荐活动 ID */
interface SavedLogFilters {
  activeTab: LogTab
  keyword: string
  moduleFilter: string
  dateRange: [string, string] | null
  behaviorDays: number
  activityIdInput: string
}

/** 读取本地缓存的筛选条件，并做基础类型校验，避免脏数据导致页面异常 */
function readSavedFilters(): Partial<SavedLogFilters> {
  try {
    const raw = localStorage.getItem(FILTER_STORAGE_KEY)
    if (!raw) return {}
    const data = JSON.parse(raw) as Partial<SavedLogFilters>
    const saved: Partial<SavedLogFilters> = {}
    if (typeof data.activeTab === 'string' && VALID_TABS.has(data.activeTab)) {
      saved.activeTab = data.activeTab
    }
    if (typeof data.keyword === 'string') saved.keyword = data.keyword
    if (typeof data.moduleFilter === 'string') saved.moduleFilter = data.moduleFilter
    if (
      Array.isArray(data.dateRange) &&
      data.dateRange.length === 2 &&
      data.dateRange.every((item) => typeof item === 'string')
    ) {
      saved.dateRange = data.dateRange as [string, string]
    }
    if (typeof data.behaviorDays === 'number' && VALID_BEHAVIOR_DAYS.has(data.behaviorDays)) {
      saved.behaviorDays = data.behaviorDays
    }
    if (typeof data.activityIdInput === 'string') saved.activityIdInput = data.activityIdInput
    return saved
  } catch {
    // 本地存储不可用或内容损坏时，忽略缓存并使用默认筛选条件
    return {}
  }
}

const savedFilters = readSavedFilters()

const activeTab = ref<LogTab>(savedFilters.activeTab ?? '')
/** 是否为日志列表类 Tab（需要展示筛选栏、表格与分页） */
const isLogTab = computed(() => activeTab.value !== 'behavior' && activeTab.value !== 'recommend')
/** 当前列表 Tab 对应的日志类型，避免把分析型 Tab 传给分页接口 */
const currentLogType = computed<LogType | ''>(() =>
  isLogTab.value ? (activeTab.value as LogType | '') : ''
)
/** 概览统计：接口总量、今日调用、异常、慢请求、登录失败与在线人数 */
const overview = ref<LogOverviewVO>({
  totalCalls: 0,
  todayCalls: 0,
  exceptionCount: 0,
  slowCount: 0,
  loginFailCount: 0,
  onlineUsers: 0
})
// 模块下拉选项，由后端日志中已出现的模块名聚合而来
const modules = ref<string[]>([])
// 当前页日志与分页状态
const list = ref<SysLogVO[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const loading = ref(false)

// ===== 筛选条件 =====
const keyword = ref(savedFilters.keyword ?? '')
const moduleFilter = ref(savedFilters.moduleFilter ?? '')
const dateRange = ref<[string, string] | null>(savedFilters.dateRange ?? null)

// ===== 行为分析 =====
const behaviorDays = ref(savedFilters.behaviorDays ?? 7)
const behavior = ref<LogBehaviorVO>({ days: 7, hotActivities: [], activeHours: [] })
const behaviorLoading = ref(false)
const hotChartRef = ref<HTMLDivElement>()
const hourChartRef = ref<HTMLDivElement>()
let hotChart: echarts.ECharts | null = null
let hourChart: echarts.ECharts | null = null

// ===== 相关推荐 =====
const activityIdInput = ref(savedFilters.activityIdInput ?? '')
const recommend = ref<LogRecommendationVO | null>(null)
const recommendLoading = ref(false)

// 任一筛选项变化时写入 localStorage，刷新或重新进入页面后自动恢复
watch(
  [activeTab, keyword, moduleFilter, dateRange, behaviorDays, activityIdInput],
  () => {
    const payload: SavedLogFilters = {
      activeTab: activeTab.value,
      keyword: keyword.value,
      moduleFilter: moduleFilter.value,
      dateRange: dateRange.value,
      behaviorDays: behaviorDays.value,
      activityIdInput: activityIdInput.value
    }
    try {
      localStorage.setItem(FILTER_STORAGE_KEY, JSON.stringify(payload))
    } catch {
      // 隐私模式或存储已满时静默失败，不影响日志查询
    }
  },
  { deep: true }
)

/** 统计卡片配置：颜色区分指标性质，数值实时取概览接口 */
const stats = computed(() => [
  { label: '接口调用总量', value: overview.value.totalCalls, icon: 'DataLine', tone: 'blue' },
  { label: '今日接口调用', value: overview.value.todayCalls, icon: 'Calendar', tone: 'green' },
  { label: '异常日志数', value: overview.value.exceptionCount, icon: 'Warning', tone: 'red' },
  { label: '慢请求数', value: overview.value.slowCount, icon: 'Timer', tone: 'orange' },
  { label: '登录失败次数', value: overview.value.loginFailCount, icon: 'Lock', tone: 'purple' },
  { label: '当前在线用户', value: overview.value.onlineUsers, icon: 'User', tone: 'cyan' }
])

/** 加载概览统计卡片数据 */
async function loadOverview() {
  overview.value = await getLogOverview()
}

/** 加载模块筛选项 */
async function loadModules() {
  modules.value = await listLogModules()
}

/** 按当前 Tab 与筛选条件加载日志 */
async function loadList() {
  loading.value = true
  try {
    const query: LogQuery = {
      page: page.value,
      size: size.value,
      logType: currentLogType.value || undefined,
      module: moduleFilter.value || undefined,
      keyword: keyword.value.trim() || undefined
    }
    if (dateRange.value?.length === 2) {
      query.startTime = `${dateRange.value[0]} 00:00:00`
      query.endTime = `${dateRange.value[1]} 23:59:59`
    }
    const res = await pageLogs(query)
    list.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

/** 切换 Tab：列表类重新查询；分析类按需加载，离开行为分析时销毁图表 */
function onTabChange() {
  page.value = 1
  if (activeTab.value === 'behavior') {
    loadBehavior()
    return
  }
  disposeBehaviorCharts()
  if (activeTab.value === 'recommend') {
    // 推荐结果由用户输入活动 ID 后主动查询，切换时不自动请求
    return
  }
  loadList()
}

/** 搜索 / 重置 */
function onSearch() {
  page.value = 1
  loadList()
}

/** 清空筛选条件并回到第一页重新查询 */
function onReset() {
  keyword.value = ''
  moduleFilter.value = ''
  dateRange.value = null
  onSearch()
}

/** 刷新统计、模块选项，以及当前 Tab 对应的数据 */
async function refresh() {
  await Promise.all([loadOverview(), loadModules()])
  if (activeTab.value === 'behavior') {
    await loadBehavior()
  } else if (activeTab.value === 'recommend') {
    if (activityIdInput.value.trim()) {
      await queryRecommend()
    }
  } else {
    await loadList()
  }
}

// ===== 行为分析 =====

/** 加载行为分析数据并渲染图表 */
async function loadBehavior() {
  behaviorLoading.value = true
  try {
    behavior.value = await getLogBehavior(behaviorDays.value)
    await nextTick()
    renderBehaviorCharts()
  } finally {
    behaviorLoading.value = false
  }
}

/** 渲染热门活动柱状图与活跃时段折线图；没有热门活动时展示空状态 */
function renderBehaviorCharts() {
  if (!behavior.value.hotActivities.length) {
    hotChart?.dispose()
    hotChart = null
  } else if (hotChartRef.value) {
    hotChart = hotChart ?? echarts.init(hotChartRef.value)
    // 横向柱状图从下往上绘制，反转一次让访问量最高的排在最上面
    const items = [...behavior.value.hotActivities].reverse()
    hotChart.setOption(
      {
        grid: { left: 130, right: 40, top: 16, bottom: 16 },
        tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
        xAxis: {
          type: 'value',
          minInterval: 1,
          axisLabel: { color: '#909399' },
          splitLine: { lineStyle: { color: '#f0f2f5' } }
        },
        yAxis: {
          type: 'category',
          data: items.map((item) => item.activityName),
          axisTick: { show: false },
          axisLine: { lineStyle: { color: '#e4e7ed' } },
          axisLabel: { color: '#606266', width: 110, overflow: 'truncate' }
        },
        series: [
          {
            name: '访问次数',
            type: 'bar',
            barWidth: 14,
            data: items.map((item) => item.visitCount),
            itemStyle: { color: '#6d84a8', borderRadius: [0, 4, 4, 0] },
            label: { show: true, position: 'right', color: '#606266' }
          }
        ]
      },
      true
    )
    hotChart.resize()
  }

  if (hourChartRef.value) {
    hourChart = hourChart ?? echarts.init(hourChartRef.value)
    hourChart.setOption(
      {
        grid: { left: 40, right: 24, top: 24, bottom: 30 },
        tooltip: { trigger: 'axis' },
        xAxis: {
          type: 'category',
          boundaryGap: false,
          data: behavior.value.activeHours.map((item) => `${item.hour}时`),
          axisLabel: { color: '#909399', interval: 3 },
          axisLine: { lineStyle: { color: '#e4e7ed' } }
        },
        yAxis: {
          type: 'value',
          minInterval: 1,
          axisLabel: { color: '#909399' },
          splitLine: { lineStyle: { color: '#f0f2f5' } }
        },
        series: [
          {
            name: '日志条数',
            type: 'line',
            smooth: true,
            symbolSize: 6,
            data: behavior.value.activeHours.map((item) => item.total),
            lineStyle: { width: 3, color: '#6d84a8' },
            itemStyle: { color: '#6d84a8' },
            areaStyle: {
              color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [
                { offset: 0, color: 'rgba(109, 132, 168, .28)' },
                { offset: 1, color: 'rgba(109, 132, 168, 0)' }
              ])
            }
          }
        ]
      },
      true
    )
    hourChart.resize()
  }
}

/** 销毁图表实例，避免切换 Tab 后残留 canvas */
function disposeBehaviorCharts() {
  hotChart?.dispose()
  hourChart?.dispose()
  hotChart = null
  hourChart = null
}

// ===== 相关推荐 =====

/** 查询相关推荐：校验活动 ID 后请求共访聚合接口 */
async function queryRecommend() {
  const activityId = activityIdInput.value.trim()
  if (!activityId) {
    ElMessage.warning('请输入活动 ID')
    return
  }
  if (!/^\d+$/.test(activityId)) {
    ElMessage.warning('活动 ID 格式不正确')
    return
  }
  recommendLoading.value = true
  try {
    recommend.value = await getLogRecommendation(activityId)
  } catch {
    // 活动不存在等错误由请求拦截器统一提示
    recommend.value = null
  } finally {
    recommendLoading.value = false
  }
}

/** 窗口尺寸变化时重绘图表 */
function resizeCharts() {
  hotChart?.resize()
  hourChart?.resize()
}

/** 清空全部日志（后端会保留本次清空操作的审计记录） */
async function doClear() {
  if (!canManage.value) return
  try {
    await ElMessageBox.confirm('确定清空全部日志？此操作不可恢复。', '清空日志', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await clearLogs()
    ElMessage.success('日志已清空')
    await refresh()
  } catch {
    // 错误提示已在请求拦截器统一弹出
  }
}

const onClear = debounce(doClear, 300)

/** 格式化 JSON 展示；非 JSON 文本原样返回 */
function prettyText(text?: string) {
  if (!text) return '—'
  try {
    return JSON.stringify(JSON.parse(text), null, 2)
  } catch {
    return text
  }
}

/** 耗时是否达到慢请求阈值 */
function isSlow(duration?: number) {
  return (duration ?? 0) >= 1000
}

onMounted(() => {
  refresh()
  window.addEventListener('resize', resizeCharts)
})

onUnmounted(() => {
  window.removeEventListener('resize', resizeCharts)
  disposeBehaviorCharts()
})
</script>

<template>
  <el-card>
    <template #header>
      <!-- 页头：标题说明与刷新、清空日志操作 -->
      <div class="log__header">
        <div class="log__heading">
          <span class="log__title">日志中心</span>
          <span class="log__subtitle">接口调用 · 登录 · 异常 · 审计全链路留痕</span>
        </div>
        <div class="log__toolbar">
          <el-button :loading="loading" @click="refresh">
            <el-icon><Refresh /></el-icon>
            <span>刷新</span>
          </el-button>
          <el-button v-if="canManage" type="danger" plain @click="onClear">清空日志</el-button>
        </div>
      </div>
    </template>

    <!-- 概览统计卡 -->
    <div class="log__stats">
      <div v-for="item in stats" :key="item.label" class="log__stat">
        <div class="log__stat-icon" :class="`log__stat-icon--${item.tone}`">
          <el-icon><component :is="item.icon" /></el-icon>
        </div>
        <div class="log__stat-body">
          <div class="log__stat-value">{{ item.value.toLocaleString() }}</div>
          <div class="log__stat-label">{{ item.label }}</div>
        </div>
      </div>
    </div>

    <!-- 功能说明 -->
    <div class="log__intro">
      <div class="log__intro-title">这套日志系统做什么</div>
      <p>
        系统在每次接口调用结束后自动采集操作人、请求路径、参数、响应、耗时与结果，
        按「操作 / 登录 / 接口 / 异常 / 审计」分类入库。登录失败、慢请求、异常响应会被
        单独统计，便于快速定位问题；后台管理类操作额外标记为审计日志，方便追溯关键变更。
      </p>
    </div>

    <!-- 类型 Tab -->
    <div class="log__tabs">
      <el-radio-group v-model="activeTab" @change="onTabChange">
        <el-radio-button v-for="tab in TABS" :key="tab.value" :value="tab.value">
          {{ tab.label }}
        </el-radio-button>
      </el-radio-group>
    </div>

    <!-- 筛选栏（仅日志列表 Tab 显示） -->
    <div v-if="isLogTab" class="log__filters">
      <el-select v-model="moduleFilter" placeholder="全部模块" clearable style="width: 140px">
        <el-option v-for="m in modules" :key="m" :label="m" :value="m" />
      </el-select>
      <el-input
        v-model="keyword"
        placeholder="用户名 / 请求路径 / 操作"
        clearable
        style="width: 240px"
        @keyup.enter="onSearch"
      />
      <el-date-picker
        v-model="dateRange"
        type="daterange"
        value-format="YYYY-MM-DD"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        style="width: 260px"
      />
      <el-button type="primary" @click="onSearch">搜索</el-button>
      <el-button @click="onReset">重置</el-button>
    </div>

    <!-- 日志表格：展开行查看请求参数、响应与异常 -->
    <el-table v-if="isLogTab" :data="list" v-loading="loading" border>
      <el-table-column type="expand" width="40">
        <template #default="{ row }">
          <div class="log__detail">
            <div class="log__detail-block">
              <div class="log__detail-title">请求参数</div>
              <pre class="log__detail-code">{{ prettyText(row.requestParams) }}</pre>
            </div>
            <div class="log__detail-block">
              <div class="log__detail-title">响应内容</div>
              <pre class="log__detail-code">{{ prettyText(row.responseBody) }}</pre>
            </div>
            <div class="log__detail-block">
              <div class="log__detail-title">异常信息</div>
              <pre class="log__detail-code log__detail-code--error">{{ row.errorMsg || '—' }}</pre>
            </div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="时间" width="170">
        <template #default="{ row }">{{ formatDate(row.createTime) }}</template>
      </el-table-column>
      <el-table-column label="用户" width="120">
        <template #default="{ row }">
          {{ row.userName || (row.userId ? `#${row.userId}` : '匿名') }}
        </template>
      </el-table-column>
      <el-table-column label="请求路径 / 操作" min-width="240">
        <template #default="{ row }">
          <div class="log__path">{{ row.operation || row.method }}</div>
          <div class="log__muted">{{ row.method }} {{ row.requestUri }}</div>
        </template>
      </el-table-column>
      <el-table-column label="模块" width="100">
        <template #default="{ row }">
          <el-tag size="small" type="info" effect="plain">{{ row.module || '其他' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="返回码" width="100" align="center">
        <template #default="{ row }">
          <el-tag size="small" :type="row.success === 1 ? 'success' : 'danger'">
            {{ row.statusCode ?? '—' }}
          </el-tag>
        </template>
      </el-table-column>
      <!-- 登录日志专属：失败原因取自响应体 message，便于定位密码错误、账号禁用等 -->
      <el-table-column v-if="activeTab === 'login'" label="失败原因" min-width="200">
        <template #default="{ row }">
          <el-tooltip
            v-if="row.success === 0 && row.errorMsg"
            :content="row.errorMsg"
            placement="top"
          >
            <span class="log__error log__ellipsis">{{ row.errorMsg }}</span>
          </el-tooltip>
          <span v-else class="log__muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="耗时" width="100" align="right">
        <template #default="{ row }">
          <span :class="{ 'log__slow': isSlow(row.duration) }">{{ row.duration ?? 0 }} ms</span>
        </template>
      </el-table-column>
      <el-table-column label="客户端 / IP" min-width="170">
        <template #default="{ row }">
          <div>{{ row.ip || '—' }}</div>
          <el-tooltip :content="row.client || '未知客户端'" placement="top">
            <div class="log__muted log__ellipsis">{{ row.client || '未知客户端' }}</div>
          </el-tooltip>
        </template>
      </el-table-column>
      <template #empty>
        <el-empty description="暂无日志" />
      </template>
    </el-table>

    <!-- 分页：仅日志列表 Tab 且存在数据时显示 -->
    <div v-if="isLogTab && total > 0" class="list-pagination">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        @change="loadList"
      />
    </div>

    <!-- 行为分析：热门活动 Top10 + 活跃时段分布 -->
    <template v-if="activeTab === 'behavior'">
      <div class="log__analysis-toolbar">
        <span class="log__muted">统计范围</span>
        <el-select v-model="behaviorDays" style="width: 120px">
          <el-option label="近 7 天" :value="7" />
          <el-option label="近 30 天" :value="30" />
          <el-option label="近 90 天" :value="90" />
        </el-select>
        <el-button type="primary" :loading="behaviorLoading" @click="loadBehavior">查询</el-button>
      </div>
      <div class="log__charts">
        <section class="log__panel">
          <h3>热门活动 Top10</h3>
          <p class="log__muted">按日志中活动详情页与报名问卷页的访问次数统计</p>
          <div v-if="behavior.hotActivities.length" ref="hotChartRef" class="log__chart" />
          <el-empty v-else description="暂无活动访问记录" />
        </section>
        <section class="log__panel">
          <h3>活跃时段分布</h3>
          <p class="log__muted">近 {{ behavior.days }} 天 · 按小时统计日志条数</p>
          <div ref="hourChartRef" class="log__chart" />
        </section>
      </div>
    </template>

    <!-- 相关推荐：基于共同访问的规则版推荐 -->
    <section v-if="activeTab === 'recommend'" class="log__panel log__recommend">
      <h3>「看过这个活动的人也看过」</h3>
      <p class="log__muted">
        基于近 30 天日志中相同用户对活动详情页与报名问卷页的访问记录聚合，规则版推荐（非机器学习）。
      </p>
      <div class="log__recommend-query">
        <el-input
          v-model="activityIdInput"
          placeholder="请输入活动 ID"
          clearable
          style="width: 220px"
          @keyup.enter="queryRecommend"
        />
        <el-button type="primary" :loading="recommendLoading" @click="queryRecommend">
          查询
        </el-button>
      </div>
      <template v-if="recommend">
        <div class="log__recommend-target">
          目标活动：{{ recommend.activityName }}（#{{ recommend.activityId }}）
        </div>
        <el-table :data="recommend.items" border>
          <el-table-column type="index" label="排名" width="70" />
          <el-table-column prop="activityName" label="活动" min-width="240" />
          <el-table-column prop="coViewCount" label="共同访问人数" width="140" align="right" />
          <template #empty>
            <el-empty description="暂无共同访问数据，可先浏览多个活动详情再试" />
          </template>
        </el-table>
      </template>
      <el-empty v-else description="输入活动 ID 查询相关推荐" />
    </section>
  </el-card>
</template>

<style scoped lang="scss">
/* 页头与整体容器 */
.log {
  &__header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: 8px;
  }

  &__heading {
    display: flex;
    align-items: baseline;
    gap: 12px;
  }

  &__title {
    font-size: 16px;
    font-weight: 600;
  }

  &__subtitle {
    color: #909399;
    font-size: 12px;
  }

  &__toolbar {
    display: flex;
    gap: 8px;
    align-items: center;
  }

  /* 概览统计卡栅格 */
  &__stats {
    display: grid;
    grid-template-columns: repeat(6, minmax(0, 1fr));
    gap: 12px;
  }

  &__stat {
    display: flex;
    align-items: center;
    gap: 12px;
    padding: 16px;
    border: 1px solid #ebeef5;
    border-radius: 8px;
    background: #fbfcfd;
  }

  &__stat-icon {
    width: 38px;
    height: 38px;
    border-radius: 8px;
    display: flex;
    align-items: center;
    justify-content: center;
    font-size: 18px;

    &--blue {
      color: #6d84a8;
      background: #edf1f6;
    }

    &--green {
      color: #52946f;
      background: #ebf5ef;
    }

    &--red {
      color: #c45656;
      background: #fcefef;
    }

    &--orange {
      color: #c98a3c;
      background: #fbf3e8;
    }

    &--purple {
      color: #8a6bb3;
      background: #f2edf9;
    }

    &--cyan {
      color: #4a8f9c;
      background: #eaf5f7;
    }
  }

  &__stat-body {
    min-width: 0;
  }

  &__stat-value {
    font-size: 20px;
    font-weight: 600;
    line-height: 1.2;
    color: #303133;
  }

  &__stat-label {
    margin-top: 4px;
    font-size: 12px;
    color: #909399;
    white-space: nowrap;
  }

  /* 功能说明条 */
  &__intro {
    margin-top: 16px;
    padding: 14px 16px;
    border-left: 3px solid var(--el-color-primary);
    border-radius: 4px;
    background: #f7f9fc;

    p {
      margin: 6px 0 0;
      color: #606266;
      font-size: 13px;
      line-height: 1.7;
    }
  }

  &__intro-title {
    font-weight: 600;
    color: #303133;
  }

  /* 日志类型 Tab */
  &__tabs {
    margin: 16px 0 12px;

    // 8 个 Tab 在窄屏下自动换行，避免横向溢出
    :deep(.el-radio-group) {
      flex-wrap: wrap;
      row-gap: 8px;
    }
  }

  /* 筛选栏 */
  &__filters {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    align-items: center;
    margin-bottom: 12px;
  }

  &__path {
    color: #303133;
  }

  &__muted {
    color: #909399;
    font-size: 12px;
  }

  &__ellipsis {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  &__slow {
    color: #c98a3c;
    font-weight: 600;
  }

  &__error {
    color: #c45656;
  }

  /* 行为分析工具栏 */
  &__analysis-toolbar {
    display: flex;
    align-items: center;
    gap: 8px;
    margin-bottom: 12px;
  }

  /* 分析图表双列布局 */
  &__charts {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px;
  }

  /* 分析面板与推荐面板 */
  &__panel {
    padding: 16px;
    border: 1px solid #ebeef5;
    border-radius: 8px;
    background: #fbfcfd;

    h3 {
      margin: 0;
      font-size: 14px;
      font-weight: 600;
      color: #303133;
    }

    p {
      margin: 6px 0 10px;
    }
  }

  &__chart {
    height: 320px;
  }

  &__recommend {
    margin-top: 4px;
  }

  &__recommend-query {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 12px 0 16px;
  }

  &__recommend-target {
    margin-bottom: 10px;
    font-size: 13px;
    color: #606266;
  }

  /* 行展开明细：请求参数、响应内容与异常信息三列 */
  &__detail {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 12px;
    padding: 12px 16px;
    background: #fafbfc;
  }

  &__detail-block {
    min-width: 0;
  }

  &__detail-title {
    margin-bottom: 6px;
    font-size: 12px;
    font-weight: 600;
    color: #606266;
  }

  &__detail-code {
    margin: 0;
    max-height: 220px;
    overflow: auto;
    padding: 10px 12px;
    border-radius: 6px;
    background: #fff;
    border: 1px solid #ebeef5;
    font-family: Consolas, Monaco, 'Courier New', monospace;
    font-size: 12px;
    line-height: 1.6;
    color: #303133;
    white-space: pre-wrap;
    word-break: break-all;

    &--error {
      color: #c45656;
    }
  }
}

/* 响应式断点：统计卡与图表随屏宽逐级降列 */
@media (max-width: 1400px) {
  .log__stats {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

/* 中等屏宽：图表改为单列 */
@media (max-width: 1200px) {
  .log__charts {
    grid-template-columns: minmax(0, 1fr);
  }
}

/* 窄屏：统计卡两列，行展开明细改为单列 */
@media (max-width: 900px) {
  .log__stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .log__detail {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
