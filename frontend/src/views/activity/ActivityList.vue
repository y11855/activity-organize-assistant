<!-- 我创建的活动列表页：发起活动、取消活动、查看活动分解树 -->
<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listMyActivities, createActivity, cancelActivity } from '@/api/activity'
import { listUsers } from '@/api/user'
import { useUserStore } from '@/stores'
import ActivityTree from '@/components/ActivityTree.vue'
import type { ActivityVO, ActivitySaveDTO, UserSimpleVO } from '@/types'
import { ACTIVITY_TAGS, debounce, formatDate } from '@/utils'

/** 路由实例：创建活动成功后跳转到活动详情页 */
const router = useRouter()
/** 用户状态仓库：用于读取当前登录用户，创建活动时排除自己 */
const userStore = useUserStore()

/** 列表分页状态：当前页数据、页码、每页条数与总记录数 */
const list = ref<ActivityVO[]>([])
const page = ref(1)
const size = ref(10)
const total = ref(0)

/** 发起活动弹窗状态：弹窗显隐、列表加载中、提交中、成员候选项 */
const dialogVisible = ref(false)
const loading = ref(false)
const creating = ref(false)
const userOptions = ref<UserSimpleVO[]>([])

/** 发起活动表单模型，字段与后端保存接口保持一致 */
const form = ref<ActivitySaveDTO>({
  title: '',
  description: '',
  introduction: '',
  startTime: '',
  endTime: '',
  location: '',
  tag: '',
  expectedCount: undefined,
  memberIds: []
})

/** 活动状态码与展示文案的映射 */
const statusMap: Record<number, string> = {
  0: '草稿',
  1: '策划中',
  2: '执行中',
  3: '已完成',
  4: '已取消',
  5: '待确认'
}

/** 取消活动对话框 */
const cancelVisible = ref(false)
const cancelTarget = ref('')
const deleteRecord = ref(false)
const cancelling = ref(false)

/** 活动分解树对话框 */
const treeVisible = ref(false)
const treeActivityId = ref('')

/** 打开活动分解树弹窗，记录目标活动 id */
function openTree(id: string) {
  treeActivityId.value = id
  treeVisible.value = true
}

/** 根据活动状态返回标签颜色：已取消危险、待确认警告、草稿与策划中灰色 */
function statusTagType(status: number): 'success' | 'danger' | 'warning' | 'info' {
  if (status === 4) return 'danger'
  if (status === 5) return 'warning'
  if (status === 0 || status === 1) return 'info'
  return 'success'
}

/** 分页加载「我创建的活动」列表，并同步总数 */
async function loadList() {
  loading.value = true
  try {
    const res = await listMyActivities({ page: page.value, size: size.value })
    list.value = res.records
    total.value = res.total
  } finally {
    loading.value = false
  }
}

/** 打开发起活动弹窗；首次打开时加载成员候选项并排除自己 */
async function openDialog() {
  dialogVisible.value = true
  // 成员选择器数据（排除自己），仅首次加载
  if (!userOptions.value.length) {
    try {
      const users = await listUsers()
      userOptions.value = users.filter((u) => String(u.id) !== String(userStore.userInfo?.id))
    } catch {
      // 错误提示已在拦截器统一弹出
    }
  }
}

/**
 * 提交新建活动：校验标题与标签后调用接口
 * 成功后关闭弹窗、重置表单并跳转到活动详情页配置 AI 生成内容；防抖 500ms 防止重复提交
 */
const onCreate = debounce(async () => {
  if (creating.value) return
  if (!form.value.title.trim()) {
    ElMessage.warning('请输入活动标题')
    return
  }
  if (!form.value.tag) {
    ElMessage.warning('请选择活动属性标签')
    return
  }

  creating.value = true
  try {
    const id = await createActivity(form.value)
    ElMessage.success('活动已创建，请配置需要 AI 生成的内容')
    dialogVisible.value = false
    form.value = {
      title: '',
      description: '',
      introduction: '',
      startTime: '',
      endTime: '',
      location: '',
      tag: '',
      expectedCount: undefined,
      memberIds: []
    }
    router.push(`/activities/${id}`)
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    creating.value = false
  }
}, 500)

/** 打开取消活动确认弹窗，默认不勾选删除记录 */
function openCancel(id: string) {
  cancelTarget.value = id
  deleteRecord.value = false
  cancelVisible.value = true
}

/** 确认取消活动：按是否勾选删除记录调用接口，成功后关闭弹窗并刷新列表 */
const onConfirmCancel = debounce(async () => {
  if (cancelling.value) return

  cancelling.value = true
  try {
    await cancelActivity(cancelTarget.value, deleteRecord.value)
    ElMessage.success(deleteRecord.value ? '活动已取消，记录及关联数据已删除' : '活动已取消，关联报名问卷已自动截止')
    cancelVisible.value = false
    loadList()
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    cancelling.value = false
  }
}, 500)

/** 删除已取消活动的记录，含级联清除任务/物料/问卷及答案/提醒/消息，不可恢复 */
async function doDeleteRecord(id: string) {
  try {
    await ElMessageBox.confirm(
      '确定删除该活动记录吗？将一并删除其任务、物料、问卷及答案、提醒、消息，且不可恢复。',
      '删除活动记录',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  await cancelActivity(id, true)
  ElMessage.success('活动记录已删除')
  loadList()
}

/** 删除记录入口，防抖 300ms 避免重复点击触发多次确认框 */
const onDeleteRecord = debounce(doDeleteRecord, 300)

/** 首次挂载时加载活动列表 */
onMounted(loadList)
</script>

<template>
  <!-- 活动列表主体：标题栏、数据表格与分页 -->
  <el-card>
    <template #header>
      <!-- 顶部标题与发起活动入口 -->
      <div class="activity-list__header">
        <span>我的活动</span>
        <el-button type="primary" @click="openDialog">发起活动</el-button>
      </div>
    </template>

    <!-- 活动数据表格：状态与操作按钮按行内状态动态展示 -->
    <el-table :data="list" v-loading="loading" border>
      <el-table-column prop="title" label="活动标题" min-width="160" />
      <el-table-column label="时间" min-width="160">
        <template #default="{ row }">
          {{ row.startTime ? formatDate(row.startTime) : '-' }} ~ {{ row.endTime ? formatDate(row.endTime) : '-' }}
        </template>
      </el-table-column>
      <el-table-column prop="location" label="地点" min-width="110" />
      <el-table-column label="属性标签" width="100" align="center">
        <template #default="{ row }">
          <el-tag v-if="row.tagName" size="small" effect="plain">{{ row.tagName }}</el-tag>
          <span v-else>-</span>
        </template>
      </el-table-column>
      <el-table-column label="人数" width="80" align="center">
        <template #default="{ row }">{{ row.expectedCount ?? '-' }}</template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }">
          <el-tag :type="statusTagType(row.status)">{{ statusMap[row.status] ?? '未知' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="280">
        <template #default="{ row }">
          <el-button link type="primary" @click="$router.push(`/activities/${row.id}`)">详情</el-button>
          <el-button link type="primary" @click="openTree(row.id)">分解树</el-button>
          <el-button
            v-if="row.status !== 4"
            link
            type="danger"
            :disabled="row.status === 1"
            @click="openCancel(row.id)"
          >
            取消
          </el-button>
          <el-button v-if="row.status === 4" link type="danger" @click="onDeleteRecord(row.id)">删除记录</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 分页区：切换页码或每页条数后重新加载列表 -->
    <div class="list-pagination">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        @change="loadList"
      />
    </div>
  </el-card>

  <!-- 发起活动弹窗：填写基本信息、时间地点与参与成员 -->
  <el-dialog v-model="dialogVisible" title="发起活动" width="680px" destroy-on-close>
    <el-form :model="form" label-width="90px" class="create-form">
      <el-form-item label="活动标题" required>
        <el-input v-model="form.title" maxlength="100" show-word-limit placeholder="例如：中秋班级联欢晚会" />
      </el-form-item>
      <el-form-item label="描述">
        <el-input
          v-model="form.description"
          type="textarea"
          :autosize="{ minRows: 2, maxRows: 5 }"
          maxlength="500"
          show-word-limit
          placeholder="一句话描述活动，AI 将自动生成策划与分工"
        />
      </el-form-item>
      <el-form-item label="活动介绍">
        <el-input
          v-model="form.introduction"
          type="textarea"
          :autosize="{ minRows: 3, maxRows: 8 }"
          maxlength="2000"
          show-word-limit
          placeholder="向参与者介绍活动是做什么的、有什么亮点，吸引报名。可留空，稍后用 AI 生成"
        />
      </el-form-item>
      <div class="create-form__row">
        <el-form-item label="开始时间">
          <el-date-picker
            v-model="form.startTime"
            type="datetime"
            value-format="YYYY-MM-DD HH:mm:ss"
            placeholder="开始时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="结束时间">
          <el-date-picker
            v-model="form.endTime"
            type="datetime"
            value-format="YYYY-MM-DD HH:mm:ss"
            placeholder="结束时间"
            style="width: 100%"
          />
        </el-form-item>
      </div>
      <el-form-item label="属性标签" required>
        <el-select v-model="form.tag" placeholder="选择活动类型，用于报名页展示与个性化推荐" style="width: 100%">
          <el-option v-for="t in ACTIVITY_TAGS" :key="t.value" :label="t.label" :value="t.value" />
        </el-select>
      </el-form-item>
      <div class="create-form__row">
        <el-form-item label="地点">
          <el-input v-model="form.location" placeholder="例如：教学楼 A301" />
        </el-form-item>
        <el-form-item label="预计人数">
          <el-input-number v-model="form.expectedCount" :min="1" :max="10000" placeholder="人数" style="width: 100%" />
        </el-form-item>
      </div>
      <el-form-item label="参与成员">
        <el-select
          v-model="form.memberIds"
          multiple
          filterable
          collapse-tags
          collapse-tags-tooltip
          placeholder="选择参与分工的成员（AI 将在他们之间分配任务）"
          style="width: 100%"
        >
          <el-option
            v-for="u in userOptions"
            :key="u.id"
            :label="u.nickname || u.username"
            :value="u.id"
          />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="dialogVisible = false">取消</el-button>
      <el-button type="primary" :loading="creating" @click="onCreate">发起</el-button>
    </template>
  </el-dialog>

  <!-- 取消活动确认弹窗：提示报名问卷将截止，可勾选级联删除记录 -->
  <el-dialog v-model="cancelVisible" title="取消活动" width="460px">
    <div class="cancel-tip">
      取消后，该活动关联的<strong>报名问卷将自动截止</strong>，新用户无法再提交报名。
    </div>
    <el-checkbox v-model="deleteRecord">同时删除该活动的记录（含任务、物料、问卷及答案、提醒、消息）</el-checkbox>
    <template #footer>
      <el-button @click="cancelVisible = false">再想想</el-button>
      <el-button type="danger" :loading="cancelling" @click="onConfirmCancel">确认取消活动</el-button>
    </template>
  </el-dialog>

  <!-- 活动分解树弹窗：按活动 id 懒加载树组件 -->
  <el-dialog v-model="treeVisible" title="活动分解树" width="720px" destroy-on-close>
    <ActivityTree v-if="treeVisible && treeActivityId" :activity-id="treeActivityId" />
  </el-dialog>
</template>

<style scoped lang="scss">
/* 顶部标题栏：标题与操作按钮两端对齐 */
.activity-list__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

/* 取消提示文案：与勾选项拉开间距并保证多行可读 */
.cancel-tip {
  margin-bottom: 12px;
  color: var(--el-text-color-regular);
  line-height: 1.6;
}

/* 发起活动表单：时间/地点等短字段两列并排，界面更紧凑整洁 */
.create-form {
  &__row {
    display: grid;
    grid-template-columns: 1fr 1fr;
    column-gap: 16px;
  }
}

/* 长文本输入：换行展示 + 纵向滚动，避免内容被裁切 */
:deep(.el-textarea__inner) {
  line-height: 1.5;
  word-break: break-all;
  white-space: pre-wrap;
}
</style>
