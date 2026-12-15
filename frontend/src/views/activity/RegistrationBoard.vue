<!--
  报名看板：活动 / 问卷切换 + 报名明细 + 题目柱状图 + 回答词云 + Excel 导出

  数据来源：
    1. listMyActivities          拿当前用户创建的活动，作为顶部「活动」筛选的可选项
    2. listQuestionnaires        拿所选活动下的问卷（报名问卷 type=1 / 反馈问卷 type=2）
    3. listResponses             拿所选问卷的报名明细，可按报名状态过滤
    4. getStatistics             拿统计结果，questions 字段已按题目聚合好选项次数与填空原文
    5. exportResponses           导出 Excel（后端已把答案转成可读文本并自适应列宽）

  图表说明：
    柱状图展示「某一道选择题」的选项被选次数，题目标题通过下拉切换；
    词云把全部填空题的原文做轻量分词后按词频渲染，没有填空数据时显示空状态。
-->
<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import * as echarts from 'echarts'
// 侧载词云扩展：注册 wordCloud 系列。echarts 必须保持 5.x，6.x 已移除该扩展依赖的内部命名空间
import 'echarts-wordcloud'
import { ElMessage } from 'element-plus'
import { getActivityDetail, listMyActivities } from '@/api/activity'
import {
  exportResponses,
  getStatistics,
  listQuestionnaires,
  listResponses
} from '@/api/questionnaire'
import type {
  ActivityVO,
  QuestionStat,
  QuestionnaireResponseVO,
  QuestionnaireVO,
  ResponseStatisticsVO
} from '@/types'
import { debounce, formatDate } from '@/utils'

const route = useRoute()

/** 当前选中的活动 id：默认取路由参数，用户可在顶部切换成自己的其他活动 */
const activityId = ref(String(route.params.id))
/** 我创建的活动列表，作为活动筛选下拉的选项 */
const activities = ref<ActivityVO[]>([])
/** 当前活动下的全部问卷 */
const questionnaires = ref<QuestionnaireVO[]>([])
/** 当前选中的问卷 id */
const questionnaireId = ref('')
/** 报名明细（受状态筛选影响） */
const responses = ref<QuestionnaireResponseVO[]>([])
/** 报名统计（含按题目维度的统计） */
const stats = ref<ResponseStatisticsVO | null>(null)
/** 报名状态筛选：undefined 表示全部 */
const statusFilter = ref<number | undefined>(undefined)
const loading = ref(false)
const exporting = ref(false)

/** 答卷详情抽屉：开关与当前查看的答卷 */
const drawerVisible = ref(false)
const drawerResponse = ref<QuestionnaireResponseVO | null>(null)

/** 柱状图当前展示第几道选择题 */
const chartIndex = ref(0)

/** 报名状态文案与标签样式：1 已报名、2 已取消 */
const STATUS_MAP: Record<number, { label: string; type: 'success' | 'info' }> = {
  1: { label: '已报名', type: 'success' },
  2: { label: '已取消', type: 'info' }
}

/** 当前问卷对象 */
const currentQuestionnaire = computed(
  () => questionnaires.value.find((item) => item.id === questionnaireId.value) ?? null
)

/** 有效报名人数（状态 1） */
const totalSigned = computed(() => stats.value?.byStatus?.[1] ?? 0)
/** 已取消报名人数（状态 2） */
const totalCanceled = computed(() => stats.value?.byStatus?.[2] ?? 0)

/** 可以画柱状图的题目：单选/多选且配置了选项 */
const barQuestions = computed<QuestionStat[]>(
  () => (stats.value?.questions ?? []).filter((item) => item.type !== 'text' && !!item.options?.length)
)

/** 柱状图当前题目；题目列表变化后下标可能越界，这里做兜底 */
const activeBarQuestion = computed<QuestionStat | null>(
  () => barQuestions.value[chartIndex.value] ?? barQuestions.value[0] ?? null
)

// ===== 图表实例与容器 =====
/** 柱状图容器 */
const barRef = ref<HTMLDivElement>()
/** 词云容器 */
const wordRef = ref<HTMLDivElement>()
let barChart: echarts.ECharts | null = null
let wordChart: echarts.ECharts | null = null

/** 词云配色：按词频排名轮转取色，保证同一份数据每次渲染颜色一致 */
const WORD_COLORS = ['#3b82f6', '#0ea5e9', '#10b981', '#f59e0b', '#ef4444', '#8b5cf6', '#ec4899', '#14b8a6']

/** 中文分词用的停用词，避免「的」「我们」「可以」这类词占据词云面积 */
const STOP_WORDS = new Set([
  '的', '了', '是', '我', '我们', '你', '你们', '他', '她', '它', '这个', '那个', '可以', '一起',
  '一些', '什么', '就是', '还有', '没有', '比较', '觉得', '希望', '但是', '所以', '因为', '如果',
  '以及', '或者', '的话', '一个', '有点', '非常', '特别', '时候', '这样', '那样', '还是', '应该',
  '可能', '需要', '知道', '现在', '已经', '不会', '不是', '没有', '自己', '大家', '时候'
])

/**
 * 轻量分词：中文按连续汉字段做 2 字滑窗切分，英文/数字按整词。
 *
 * 不引入分词库的理由：词云只需要高频词，2-gram 对「喜欢安静观影」这类短句效果足够，
 * 且纯前端实现、无额外依赖、构建体积不变。
 */
function tokenize(text: string): string[] {
  const tokens: string[] = []
  const segments = text
    .replace(/[\s，。、；：！？""''（）()【】\[\]…,.!?;:/\\|~`@#$%^&*+=_-]+/g, ' ')
    .split(' ')
  for (const segment of segments) {
    if (!segment) continue
    // 纯英文/数字：整词保留，长度 1 的丢弃（多为冠词或无意义单字母）
    if (/^[a-zA-Z0-9]+$/.test(segment)) {
      if (segment.length >= 2) tokens.push(segment.toLowerCase())
      continue
    }
    // 中文：单字直接保留，多字取相邻 2 字组合
    if (segment.length === 1) {
      tokens.push(segment)
    } else {
      for (let i = 0; i < segment.length - 1; i++) {
        tokens.push(segment.slice(i, i + 2))
      }
    }
  }
  return tokens.filter((word) => !STOP_WORDS.has(word))
}

/** 汇总所有填空题原文的词频，取前 80 个高频词供词云渲染 */
const wordCloudData = computed<{ name: string; value: number }[]>(() => {
  const counter = new Map<string, number>()
  for (const question of stats.value?.questions ?? []) {
    if (question.type !== 'text' || !question.textAnswers?.length) continue
    for (const answer of question.textAnswers) {
      for (const word of tokenize(answer)) {
        counter.set(word, (counter.get(word) ?? 0) + 1)
      }
    }
  }
  return [...counter.entries()]
    .sort((a, b) => b[1] - a[1])
    .slice(0, 80)
    .map(([name, value]) => ({ name, value }))
})

/** 是否有可展示的词云数据 */
const hasWordCloud = computed(() => wordCloudData.value.length > 0)

/**
 * 渲染柱状图：展示当前选择题每个选项被选择的次数。
 *
 * 没有选择题时销毁实例，避免容器被 v-if 移除后残留 canvas。
 */
function renderBarChart() {
  const question = activeBarQuestion.value
  if (!barRef.value || !question) {
    barChart?.dispose()
    barChart = null
    return
  }
  barChart = barChart ?? echarts.init(barRef.value)
  const labels = (question.options ?? []).map((item) => item.label)
  const counts = (question.options ?? []).map((item) => item.count)
  barChart.setOption(
    {
      grid: { left: 48, right: 24, top: 32, bottom: labels.length > 5 ? 72 : 40 },
      tooltip: { trigger: 'axis', axisPointer: { type: 'shadow' } },
      xAxis: {
        type: 'category',
        data: labels,
        // 选项多时倾斜标签，避免文字互相覆盖
        axisLabel: { interval: 0, rotate: labels.length > 5 ? 30 : 0, fontSize: 12 }
      },
      yAxis: { type: 'value', minInterval: 1, name: '人数' },
      series: [
        {
          type: 'bar',
          data: counts,
          barMaxWidth: 56,
          itemStyle: { color: '#409eff', borderRadius: [4, 4, 0, 0] },
          label: { show: true, position: 'top', formatter: '{c} 人' }
        }
      ]
    },
    true
  )
  barChart.resize()
}

/** 渲染词云：词频越高字号越大；无数据时销毁实例并展示空状态 */
function renderWordCloud() {
  if (!wordRef.value || !hasWordCloud.value) {
    wordChart?.dispose()
    wordChart = null
    return
  }
  wordChart = wordChart ?? echarts.init(wordRef.value)
  const data = wordCloudData.value.map((item, index) => ({
    ...item,
    textStyle: { color: WORD_COLORS[index % WORD_COLORS.length] }
  }))
  wordChart.setOption(
    {
      tooltip: {
        formatter: (params: any) => `${params.name}：出现 ${params.value} 次`
      },
      series: [
        {
          type: 'wordCloud',
          shape: 'circle',
          left: 'center',
          top: 'center',
          width: '92%',
          height: '92%',
          sizeRange: [13, 42],
          rotationRange: [0, 0],
          gridSize: 8,
          textStyle: { fontWeight: 600 },
          data
        } as any
      ]
    },
    true
  )
  wordChart.resize()
}

/** 数据更新后等 DOM 渲染完再画图：v-if 切换会让容器重新创建 */
function renderCharts() {
  nextTick(() => {
    renderBarChart()
    renderWordCloud()
  })
}

/** 切换柱状图题目 */
function onChartIndexChange() {
  renderBarChart()
}

/** 窗口尺寸变化时让两张图跟随容器重算尺寸 */
function handleResize() {
  barChart?.resize()
  wordChart?.resize()
}

// ===== 数据加载 =====

/** 加载我创建的活动；路由带入的活动不在列表时补查一次详情，保证下拉能显示活动名 */
async function loadActivities() {
  try {
    const page = await listMyActivities({ page: 1, size: 100 })
    activities.value = page.records ?? []
  } catch {
    activities.value = []
  }
  if (activityId.value && !activities.value.some((item) => item.id === activityId.value)) {
    try {
      const detail = await getActivityDetail(activityId.value)
      activities.value = [detail, ...activities.value]
    } catch {
      // 无权查看或被删除时忽略，页面仍会按活动 id 尝试加载问卷
    }
  }
}

/** 加载所选活动下的问卷，并默认选中报名问卷（type=1） */
async function loadQuestionnaires() {
  questionnaires.value = await listQuestionnaires(activityId.value)
  const registration = questionnaires.value.find((item) => !item.type || item.type === 1)
  questionnaireId.value = registration?.id ?? questionnaires.value[0]?.id ?? ''
}

/** 按当前状态筛选条件加载报名明细 */
async function loadResponses() {
  if (!questionnaireId.value) {
    responses.value = []
    return
  }
  responses.value = await listResponses(questionnaireId.value, statusFilter.value)
}

/** 加载报名统计并重绘图表 */
async function loadStats() {
  if (!questionnaireId.value) {
    stats.value = null
    renderCharts()
    return
  }
  stats.value = await getStatistics(questionnaireId.value)
  chartIndex.value = 0
  renderCharts()
}

/** 首次进入或切换活动：重置状态后重新加载问卷、明细与统计 */
async function reloadAll() {
  loading.value = true
  try {
    statusFilter.value = undefined
    await loadQuestionnaires()
    await Promise.all([loadResponses(), loadStats()])
  } finally {
    loading.value = false
  }
}

/** 活动切换：重新拉该活动下的问卷与数据 */
async function onActivityChange() {
  await reloadAll()
}

/** 问卷切换：重新拉明细与统计 */
async function onQuestionnaireChange() {
  loading.value = true
  try {
    await Promise.all([loadResponses(), loadStats()])
  } finally {
    loading.value = false
  }
}

/** 报名状态切换后只重新加载明细（统计口径固定为全部有效报名） */
function onStatusChange() {
  loadResponses()
}

// ===== 明细与详情 =====

/** 解析答卷 JSON，返回 [{question, answer}] 结构；格式异常时返回空数组 */
function parseAnswer(answer?: string): { question: string; answer: unknown }[] {
  if (!answer) return []
  try {
    const parsed = JSON.parse(answer)
    return Array.isArray(parsed) ? parsed : []
  } catch {
    return []
  }
}

/** 把单个答案值转成展示文本：多选用顿号连接，空值显示「未填写」 */
function answerText(value: unknown): string {
  if (value === null || value === undefined || value === '') return '未填写'
  if (Array.isArray(value)) return value.length ? value.join('、') : '未填写'
  return String(value)
}

/** 表格里的答案为多题合并展示，这里只给出「共 N 题」的提示，具体内容进详情看 */
function answerCount(row: QuestionnaireResponseVO): number {
  return parseAnswer(row.answer).filter((item) => answerText(item.answer) !== '未填写').length
}

/** 打开答卷详情抽屉 */
function openDetail(row: QuestionnaireResponseVO) {
  drawerResponse.value = row
  drawerVisible.value = true
}

/** 抽屉标题：姓名 + 提交时间 */
const drawerTitle = computed(() => {
  const row = drawerResponse.value
  if (!row) return '答卷详情'
  return `${row.respondentName ?? '未知用户'} 的答卷`
})

/** 抽屉内逐题答案列表 */
const drawerItems = computed(() => parseAnswer(drawerResponse.value?.answer))

// ===== 导出 =====

/** 导出当前问卷的报名名单；文件名带上问卷标题便于区分 */
async function doExport() {
  if (!currentQuestionnaire.value || exporting.value) return
  exporting.value = true
  try {
    const blob = await exportResponses(currentQuestionnaire.value.id)
    const url = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = `报名人员名单_${currentQuestionnaire.value.title}.xlsx`
    link.click()
    window.URL.revokeObjectURL(url)
    ElMessage.success('导出成功')
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    exporting.value = false
  }
}

/** 导出入口，防抖 300ms 避免连点产生多次下载 */
const onExport = debounce(doExport, 300)

/** 问卷下拉的展示文案：区分报名问卷与反馈问卷 */
function questionLabel(questionnaire: QuestionnaireVO): string {
  const type = !questionnaire.type || questionnaire.type === 1 ? '报名问卷' : '反馈问卷'
  return `${questionnaire.title}（${type}）`
}

/** 首次挂载：先拿活动列表，再加载当前活动的问卷与数据 */
onMounted(async () => {
  loading.value = true
  try {
    await loadActivities()
    await loadQuestionnaires()
    await Promise.all([loadResponses(), loadStats()])
  } finally {
    loading.value = false
  }
  window.addEventListener('resize', handleResize)
})

/** 卸载时移除监听并销毁图表实例，避免内存泄漏 */
onUnmounted(() => {
  window.removeEventListener('resize', handleResize)
  barChart?.dispose()
  wordChart?.dispose()
  barChart = null
  wordChart = null
})
</script>

<template>
  <div v-loading="loading" class="board">
    <!-- 筛选栏：活动 -> 问卷 -> 导出 -->
    <el-card shadow="never" class="board__filter">
      <div class="board__filter-row">
        <span class="board__label">活动</span>
        <el-select
          v-model="activityId"
          filterable
          placeholder="选择活动"
          class="board__select"
          @change="onActivityChange"
        >
          <el-option
            v-for="item in activities"
            :key="item.id"
            :label="item.title"
            :value="item.id"
          />
        </el-select>

        <span class="board__label">问卷</span>
        <el-select
          v-model="questionnaireId"
          placeholder="选择问卷"
          class="board__select board__select--wide"
          @change="onQuestionnaireChange"
        >
          <el-option
            v-for="item in questionnaires"
            :key="item.id"
            :label="questionLabel(item)"
            :value="item.id"
          />
        </el-select>

        <div class="board__grow"></div>
        <el-button type="primary" :loading="exporting" :disabled="!questionnaireId" @click="onExport">
          导出 Excel
        </el-button>
      </div>
    </el-card>

    <!-- 该活动下没有任何问卷 -->
    <el-card v-if="!questionnaires.length" shadow="never">
      <el-empty description="该活动暂无问卷，请先在活动详情中生成报名问卷" />
    </el-card>

    <template v-else>
      <!-- 概览指标 -->
      <el-card shadow="never" class="board__card">
        <template #header>
          <div class="board__header">
            <div>
              <div class="board__title">{{ currentQuestionnaire?.title }}</div>
              <div class="board__subtitle">{{ currentQuestionnaire?.description }}</div>
            </div>
            <el-tag
              :type="currentQuestionnaire?.status === 1 ? 'success' : currentQuestionnaire?.status === 2 ? 'info' : 'warning'"
              size="large"
            >
              {{ currentQuestionnaire?.status === 1 ? '已发布' : currentQuestionnaire?.status === 2 ? '已截止' : '未发布' }}
            </el-tag>
          </div>
        </template>
        <el-row :gutter="16">
          <el-col :span="6">
            <el-statistic title="报名总人数" :value="stats?.total ?? 0" />
          </el-col>
          <el-col :span="6">
            <el-statistic title="有效报名" :value="totalSigned">
              <template #suffix>
                <el-tag type="success" size="small" class="board__stat-tag">已报名</el-tag>
              </template>
            </el-statistic>
          </el-col>
          <el-col :span="6">
            <el-statistic title="已取消" :value="totalCanceled" />
          </el-col>
          <el-col :span="6">
            <el-statistic title="题目数" :value="stats?.questions?.length ?? 0" />
          </el-col>
        </el-row>
      </el-card>

      <!-- 图表区：选项柱状图 + 自由回答词云 -->
      <el-row :gutter="16" class="board__row">
        <el-col :span="14">
          <el-card shadow="never">
            <template #header>
              <div class="board__chart-header">
                <span>选项选择次数</span>
                <el-select
                  v-if="barQuestions.length > 1"
                  v-model="chartIndex"
                  size="small"
                  class="board__chart-select"
                  @change="onChartIndexChange"
                >
                  <el-option
                    v-for="(item, index) in barQuestions"
                    :key="item.question"
                    :label="item.question"
                    :value="index"
                  />
                </el-select>
              </div>
            </template>
            <div v-if="activeBarQuestion" class="board__chart" ref="barRef"></div>
            <el-empty v-else description="暂无选择题数据" :image-size="80" />
          </el-card>
        </el-col>

        <el-col :span="10">
          <el-card shadow="never">
            <template #header>
              <div class="board__chart-header">
                <span>自由回答词云</span>
                <el-tag v-if="hasWordCloud" type="info" size="small">
                  共 {{ wordCloudData.length }} 个高频词
                </el-tag>
              </div>
            </template>
            <div v-if="hasWordCloud" class="board__chart" ref="wordRef"></div>
            <el-empty v-else description="暂无自由回答内容" :image-size="80" />
          </el-card>
        </el-col>
      </el-row>

      <!-- 明细区：报名人员表格 + 报名时间线 -->
      <el-row :gutter="16" class="board__row">
        <el-col :span="16">
          <el-card shadow="never">
            <template #header>
              <div class="board__chart-header">
                <span>报名人员明细</span>
                <el-radio-group v-model="statusFilter" size="small" @change="onStatusChange">
                  <el-radio-button :value="undefined">全部</el-radio-button>
                  <el-radio-button :value="1">已报名</el-radio-button>
                  <el-radio-button :value="2">已取消</el-radio-button>
                </el-radio-group>
              </div>
            </template>
            <el-table :data="responses" border stripe size="default">
              <el-table-column label="序号" width="64" align="center">
                <template #default="{ $index }">{{ $index + 1 }}</template>
              </el-table-column>
              <el-table-column prop="respondentName" label="姓名" min-width="120" show-overflow-tooltip />
              <el-table-column label="状态" width="96" align="center">
                <template #default="{ row }">
                  <el-tag :type="STATUS_MAP[row.status]?.type ?? 'info'" size="small">
                    {{ STATUS_MAP[row.status]?.label ?? '已报名' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="答卷" width="110" align="center">
                <template #default="{ row }">
                  <span class="board__muted">共 {{ answerCount(row as QuestionnaireResponseVO) }} 项</span>
                </template>
              </el-table-column>
              <el-table-column label="提交时间" width="170" align="center">
                <template #default="{ row }">
                  {{ row.submitTime ? formatDate(row.submitTime) : '-' }}
                </template>
              </el-table-column>
              <el-table-column label="操作" width="110" align="center" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" @click="openDetail(row as QuestionnaireResponseVO)">
                    查看答卷
                  </el-button>
                </template>
              </el-table-column>
              <template #empty>
                <el-empty description="暂无报名记录" :image-size="70" />
              </template>
            </el-table>
          </el-card>
        </el-col>

        <el-col :span="8">
          <el-card shadow="never">
            <template #header>报名时间线</template>
            <div v-if="stats?.timeline?.length" class="timeline">
              <div v-for="item in stats.timeline" :key="item.date" class="timeline__item">
                <div class="timeline__date">{{ item.date }}</div>
                <div class="timeline__bar">
                  <div
                    class="timeline__fill"
                    :style="{ width: (item.count / (stats.timeline[0]?.count || 1)) * 100 + '%' }"
                  ></div>
                </div>
                <div class="timeline__count">{{ item.count }} 人</div>
              </div>
            </div>
            <el-empty v-else description="暂无报名数据" :image-size="80" />
          </el-card>
        </el-col>
      </el-row>
    </template>

    <!-- 答卷详情抽屉：点开才展示逐题答案，避免表格里堆大段文本 -->
    <el-drawer v-model="drawerVisible" :title="drawerTitle" size="480px">
      <div v-if="drawerItems.length" class="answer-list">
        <div v-for="(item, index) in drawerItems" :key="index" class="answer-item">
          <div class="answer-item__question">{{ index + 1 }}. {{ item.question }}</div>
          <div class="answer-item__value">{{ answerText(item.answer) }}</div>
        </div>
        <div class="answer-meta">
          提交时间：{{ drawerResponse?.submitTime ? formatDate(drawerResponse.submitTime) : '-' }}
        </div>
      </div>
      <el-empty v-else description="该答卷没有可展示的内容" :image-size="80" />
    </el-drawer>
  </div>
</template>

<style scoped lang="scss">
/* 页面整体：卡片之间留出统一间距 */
.board {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.board__filter-row {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.board__label {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.board__select {
  width: 220px;
}

.board__select--wide {
  width: 260px;
}

.board__grow {
  flex: 1;
}

.board__header,
.board__chart-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.board__title {
  font-size: 17px;
  font-weight: 600;
}

.board__subtitle {
  margin-top: 4px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.board__stat-tag {
  margin-left: 6px;
}

/* 图表容器固定高度，避免空数据与有数据时高度跳动 */
.board__chart {
  width: 100%;
  height: 300px;
}

.board__chart-select {
  width: 200px;
}

.board__muted {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

/* 报名时间线 */
.timeline {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.timeline__item {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
}

.timeline__date {
  width: 92px;
  color: var(--el-text-color-secondary);
  flex-shrink: 0;
}

.timeline__bar {
  flex: 1;
  height: 16px;
  background: var(--el-fill-color-light);
  border-radius: 8px;
  overflow: hidden;
}

.timeline__fill {
  height: 100%;
  background: linear-gradient(90deg, #9aabc4, #b8c3d1);
  border-radius: 8px;
  min-width: 4px;
}

.timeline__count {
  width: 54px;
  text-align: right;
  color: var(--el-text-color-regular);
  flex-shrink: 0;
}

/* 答卷详情：逐题纵向排列 */
.answer-list {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.answer-item__question {
  font-size: 14px;
  color: var(--el-text-color-secondary);
  margin-bottom: 6px;
}

.answer-item__value {
  font-size: 15px;
  line-height: 1.6;
  padding: 10px 12px;
  border-radius: 6px;
  background: var(--el-fill-color-light);
  word-break: break-word;
  white-space: pre-wrap;
}

.answer-meta {
  margin-top: 8px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
  text-align: right;
}
</style>
