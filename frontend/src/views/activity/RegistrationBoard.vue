<!-- 报名看板页：查看问卷报名统计与报名明细并导出 -->
<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { listQuestionnaires } from '@/api/questionnaire'
import { listResponses, getStatistics, exportResponses } from '@/api/questionnaire'
import type { QuestionnaireVO, QuestionnaireResponseVO, ResponseStatisticsVO } from '@/types'
import { formatDate, debounce } from '@/utils'

/** 当前路由：从路径参数中取出活动 id */
const route = useRoute()
/** 所属活动 id */
const activityId = String(route.params.id)

/** 活动下全部问卷，用于筛出报名问卷 */
const questionnaires = ref<QuestionnaireVO[]>([])
/** 报名问卷（类型为空或类型 1） */
const regQ = ref<QuestionnaireVO | null>(null)
/** 报名明细列表，受状态筛选影响 */
const responses = ref<QuestionnaireResponseVO[]>([])
/** 报名统计数据：总数、按状态计数与时间线 */
const stats = ref<ResponseStatisticsVO | null>(null)
const loading = ref(false)
/** 报名明细状态筛选：未设置表示全部 */
const statusFilter = ref<number | undefined>(undefined)
const exporting = ref(false)

/** 报名记录状态映射：1 已报名、2 已取消 */
const statusMap: Record<number, { label: string; type: 'success' | 'info' | 'danger' | 'warning' }> = {
  1: { label: '已报名', type: 'success' },
  2: { label: '已取消', type: 'info' }
}

/** 有效报名人数（状态 1） */
const totalSigned = computed(() => stats.value?.byStatus?.[1] ?? 0)
/** 已取消报名人数（状态 2） */
const totalCanceled = computed(() => stats.value?.byStatus?.[2] ?? 0)

/** 看板初始化：加载问卷列表并定位报名问卷，随后并行拉取明细与统计 */
async function load() {
  loading.value = true
  try {
    questionnaires.value = await listQuestionnaires(activityId)
    regQ.value = questionnaires.value.find((q) => !q.type || q.type === 1) ?? null
    if (regQ.value) {
      await Promise.all([loadResponses(), loadStats()])
    }
  } finally {
    loading.value = false
  }
}

/** 按当前状态筛选条件加载报名明细 */
async function loadResponses() {
  if (!regQ.value) return
  responses.value = await listResponses(regQ.value.id, statusFilter.value)
}

/** 加载报名统计数据 */
async function loadStats() {
  if (!regQ.value) return
  stats.value = await getStatistics(regQ.value.id)
}

/** 切换报名状态筛选后重新加载明细 */
function onStatusChange() {
  loadResponses()
}

/** 导出报名名单：将后端返回的文件流转为浏览器下载，并提示导出结果 */
async function doExport() {
  if (!regQ.value || exporting.value) return
  exporting.value = true
  try {
    const blob = await exportResponses(regQ.value.id)
    const url = window.URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = `报名人员名单_${regQ.value.title}.xlsx`
    a.click()
    window.URL.revokeObjectURL(url)
    ElMessage.success('导出成功')
  } catch {
    // 错误已在拦截器处理
  } finally {
    exporting.value = false
  }
}

/** 解析 answer JSON，取可读摘要 */
function answerSummary(answer?: string): string {
  if (!answer) return '-'
  try {
    const obj = JSON.parse(answer)
    if (Array.isArray(obj)) {
      return obj.map((it: any) => `${it.title ?? ''}: ${it.value ?? it.answer ?? ''}`).join('；')
    }
    return answer
  } catch {
    return answer
  }
}

/** 导出入口，防抖 300ms 避免重复点击产生多次下载 */
const onExport = debounce(doExport, 300)

/** 首次挂载时初始化看板数据 */
onMounted(load)
</script>

<template>
  <!-- 看板整体：未找到报名问卷时展示空状态，否则展示统计、明细与时间线 -->
  <div v-loading="loading">
    <!-- 空状态：活动未创建报名问卷 -->
    <el-card v-if="!regQ">
      <el-empty description="该活动暂无报名问卷" />
    </el-card>

    <template v-else>
      <!-- 概览卡片：问卷标题、导出 Excel 入口与报名统计 -->
      <el-card style="margin-bottom: 16px">
        <template #header>
          <!-- 顶部标题栏：问卷信息与导出按钮两端对齐 -->
          <div class="board__header">
            <div>
              <div style="font-size: 18px; font-weight: 600">{{ regQ.title }}</div>
              <div style="color: var(--el-text-color-secondary); font-size: 13px; margin-top: 4px">
                {{ regQ.description }}
              </div>
            </div>
            <el-button type="primary" :loading="exporting" @click="onExport">导出 Excel</el-button>
          </div>
        </template>

        <!-- 统计指标：总人数、有效报名、已取消与问卷当前状态 -->
        <el-row :gutter="16">
          <el-col :span="6">
            <el-statistic title="报名总人数" :value="stats?.total ?? 0" />
          </el-col>
          <el-col :span="6">
            <el-statistic title="已报名" :value="totalSigned">
              <template #suffix><el-tag type="success" size="small" style="margin-left: 6px">有效</el-tag></template>
            </el-statistic>
          </el-col>
          <el-col :span="6">
            <el-statistic title="已取消" :value="totalCanceled" />
          </el-col>
          <el-col :span="6">
            <div class="status-stat">
              <div class="status-stat__label">问卷状态</div>
              <el-tag :type="regQ.status === 1 ? 'success' : regQ.status === 2 ? 'info' : 'warning'" size="large">
                {{ regQ.status === 1 ? '已发布' : regQ.status === 2 ? '已截止' : '未发布' }}
              </el-tag>
            </div>
          </el-col>
        </el-row>
      </el-card>

      <!-- 下半区：左侧报名明细，右侧报名时间线 -->
      <el-row :gutter="16">
        <el-col :span="16">
          <el-card>
            <template #header>报名人员明细</template>
            <!-- 状态筛选：切换后按所选状态重新加载明细 -->
            <div style="margin-bottom: 12px">
              <el-radio-group v-model="statusFilter" @change="onStatusChange">
                <el-radio-button :value="undefined">全部</el-radio-button>
                <el-radio-button :value="1">已报名</el-radio-button>
                <el-radio-button :value="2">已取消</el-radio-button>
              </el-radio-group>
            </div>
            <!-- 报名明细表格：回答内容经 answerSummary 转为可读文本 -->
            <el-table :data="responses" border stripe>
              <el-table-column label="序号" width="70" align="center">
                <template #default="{ $index }">{{ $index + 1 }}</template>
              </el-table-column>
              <el-table-column prop="respondentName" label="姓名" width="140" />
              <el-table-column label="状态" width="100" align="center">
                <template #default="{ row }">
                  <el-tag :type="statusMap[row.status]?.type ?? 'info'">
                    {{ statusMap[row.status]?.label ?? '已报名' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="回答内容" min-width="240">
                <template #default="{ row }">{{ answerSummary(row.answer) }}</template>
              </el-table-column>
              <el-table-column label="提交时间" width="170">
                <template #default="{ row }">{{ row.submitTime ? formatDate(row.submitTime) : '-' }}</template>
              </el-table-column>
            </el-table>
          </el-card>
        </el-col>

        <el-col :span="8">
          <el-card>
            <template #header>报名时间线</template>
            <!-- 时间线：按日期展示报名人数，条形宽度以峰值日为基准换算 -->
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
  </div>
</template>

<style scoped lang="scss">
/* 顶部标题栏：问卷信息与导出按钮两端对齐 */
.board__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

/* 时间线整体：纵向排列各日期条目 */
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
  width: 60px;
  text-align: right;
  color: var(--el-text-color-regular);
  flex-shrink: 0;
}

/* 问卷状态指标：标签与数值纵向排列 */
.status-stat {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.status-stat__label {
  color: var(--el-text-color-secondary);
  font-size: 14px;
}
</style>
