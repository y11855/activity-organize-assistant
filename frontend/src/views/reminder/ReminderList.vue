<!-- 我的提醒列表页：查看定时提醒并取消 -->
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import dayjs from 'dayjs'
import { listMyReminders, cancelReminder } from '@/api/reminder'
import type { ReminderVO } from '@/types'

/** 路由实例：跳转活动列表页创建提醒 */
const router = useRouter()
/** 提醒列表与加载状态 */
const reminders = ref<ReminderVO[]>([])
const loading = ref(false)

/** 提醒状态映射：文案与标签颜色 */
const statusMap: Record<number, { label: string; type: 'primary' | 'success' | 'warning' | 'info' | 'danger' }> = {
  0: { label: '待触发', type: 'warning' },
  1: { label: '已发送', type: 'success' },
  2: { label: '已取消', type: 'info' },
  3: { label: '发送失败', type: 'danger' }
}

/** 触发时间格式化为「年-月-日 时:分」 */
const formatTime = (t: string) => (t ? dayjs(t).format('YYYY-MM-DD HH:mm') : '')

/** 加载发给我的提醒列表 */
async function load() {
  loading.value = true
  try {
    reminders.value = await listMyReminders()
  } finally {
    loading.value = false
  }
}

/** 取消提醒：仅待触发状态可取消，二次确认后调用接口并刷新列表 */
const onCancel = async (r: ReminderVO) => {
  if (r.status !== 0) {
    ElMessage.warning('只有待触发的提醒可以取消')
    return
  }
  try {
    await ElMessageBox.confirm(`确认取消提醒「${r.title}」吗？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  await cancelReminder(r.id)
  ElMessage.success('已取消')
  load()
}

/** 首次挂载时加载提醒列表 */
onMounted(load)
</script>

<template>
  <el-card v-loading="loading">
    <template #header>
      <!-- 顶部标题栏：标题与创建提醒入口两端对齐 -->
      <div class="reminder__header">
        <span>发给我的提醒</span>
        <el-button type="primary" link @click="router.push('/activities')">去活动中创建提醒</el-button>
      </div>
    </template>

    <!-- 空状态：没有任何提醒时给出创建路径引导 -->
    <el-empty v-if="!reminders.length" description="暂无提醒，可在活动详情中给自己或成员创建定时提醒" />

    <!-- 提醒时间线：按触发时间排列，待触发的提醒可取消 -->
    <el-timeline v-else>
      <el-timeline-item
        v-for="r in reminders"
        :key="r.id"
        :type="r.status === 0 ? 'warning' : r.status === 1 ? 'success' : r.status === 3 ? 'danger' : 'info'"
        placement="top"
      >
        <el-card shadow="hover" class="reminder__card">
          <div class="reminder__row">
            <span class="reminder__title">{{ r.title }}</span>
            <el-tag :type="statusMap[r.status]?.type" size="small" effect="light">
              {{ statusMap[r.status]?.label }}
            </el-tag>
          </div>
          <div v-if="r.content" class="reminder__content">{{ r.content }}</div>
          <div class="reminder__footer">
            <span class="reminder__time">
              <el-icon><Clock /></el-icon>
              {{ formatTime(r.triggerTime) }}
            </span>
            <el-button
              v-if="r.status === 0"
              type="danger"
              link
              size="small"
              @click="onCancel(r)"
            >取消</el-button>
          </div>
        </el-card>
      </el-timeline-item>
    </el-timeline>
  </el-card>
</template>

<style scoped lang="scss">
/* 提醒页布局：标题栏、卡片、内容与底部时间行 */
.reminder {
  &__header {
    display: flex;
    align-items: center;
    justify-content: space-between;
  }
  &__card {
    margin-bottom: 4px;
  }
  &__row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
  }
  &__title {
    font-weight: 600;
    font-size: 15px;
  }
  &__content {
    margin-top: 8px;
    color: #606266;
    font-size: 13px;
    line-height: 1.6;
  }
  &__footer {
    margin-top: 10px;
    padding-top: 8px;
    border-top: 1px solid #f0f0f0;
    display: flex;
    align-items: center;
    justify-content: space-between;
  }
  &__time {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    color: #909399;
    font-size: 12px;
  }
}
</style>
