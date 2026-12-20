<!-- 活动详情页：查看活动信息与任务分工、AI 生成内容编辑发布 -->
<script setup lang="ts">
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getActivityDetail,
  generateReview,
  confirmTasks,
  generateActivityContent,
  getActivityDraft,
  updateActivityDraft,
  publishActivity,
  listEventLogs,
  addEventLog,
  deleteEventLog
} from '@/api/activity'
import { listUsers } from '@/api/user'
import { listReminders, updateReminder, cancelReminder, createReminder } from '@/api/reminder'
import { useUserStore } from '@/stores'
import {
  deleteActivityFile,
  fileDownloadUrl,
  listActivityFiles,
  uploadNamedFile,
  uploadFile
} from '@/api/file'
import { CHUNK_THRESHOLD, ResumableDownload, uploadChunked } from '@/utils/fileTransfer'
import type {
  ActivityVO,
  ActivityDraftVO,
  ActivityFileVO,
  GenerateOptions,
  QuestionDraft,
  TaskAssignDTO,
  UserSimpleVO,
  ActivityEventLogVO,
  ReminderVO
} from '@/types'
import { debounce, formatDate } from '@/utils'
import ActivityChat from '@/components/ActivityChat.vue'

/** 当前路由：活动 id 决定页面数据来源 */
const route = useRoute()
const router = useRouter()
/** 用户状态仓库：判断当前用户是否为创建者及权限 */
const userStore = useUserStore()
/** 当前活动 id */
const id = String(route.params.id)
/** 活动详情数据 */
const detail = ref<ActivityVO | null>(null)
/** 页面加载状态 */
const loading = ref(false)
/** 各操作的进行中标记：复盘生成、分工确认、发布、草稿保存、AI 生成 */
const reviewing = ref(false)
const confirming = ref(false)
const publishing = ref(false)
const savingDraft = ref(false)
const generating = ref(false)
/** 活动讨论抽屉 */
const chatVisible = ref(false)

/** 当前用户是否可管理活动：创建者，或拥有 activity:manage 权限的活动负责人 */
const isCreator = computed(
  () =>
    String(detail.value?.creatorId ?? '') === String(userStore.userInfo?.id ?? '') ||
    userStore.hasPermission('activity:manage')
)

/** AI 生成内容草稿（待确认状态下的预览/编辑数据） */
const draft = ref<ActivityDraftVO | null>(null)
const draftLoading = ref(false)
/** 生成项配置对话框 */
const optionVisible = ref(false)
const options = ref<GenerateOptions>({
  tasks: true,
  materials: true,
  questionnaire: true,
  reminders: true,
  introduction: true
})
/** 全部启用用户（用于映射草稿负责人） */
const allUsers = ref<UserSimpleVO[]>([])
/** 可选人员：仅活动创建者与参与成员，用于任务负责人与提醒对象 */
const userOptions = computed(() => {
  const memberIds = detail.value?.memberIds
  // 旧数据可能没有成员 ID，此时不过滤，避免下拉选项为空
  if (!memberIds?.length) return allUsers.value
  const allowed = new Set(memberIds.map(String))
  return allUsers.value.filter((u) => allowed.has(String(u.id)))
})

/** 配置表勾选项 ↔ options 的映射 */
const checkedOptions = computed<string[]>({
  get() {
    const list: string[] = []
    if (options.value.tasks) list.push('tasks')
    if (options.value.materials) list.push('materials')
    if (options.value.questionnaire) list.push('questionnaire')
    if (options.value.reminders) list.push('reminders')
    if (options.value.introduction) list.push('introduction')
    return list
  },
  set(value: string[]) {
    options.value = {
      tasks: value.includes('tasks'),
      materials: value.includes('materials'),
      questionnaire: value.includes('questionnaire'),
      reminders: value.includes('reminders'),
      introduction: value.includes('introduction')
    }
  }
})

/** 任务状态码与展示文案的映射 */
const taskStatusMap: Record<number, string> = { 0: '待开始', 1: '进行中', 2: '已完成', 3: '已逾期' }
/** 任务状态对应的标签颜色 */
const taskStatusType: Record<number, 'info' | 'primary' | 'success' | 'danger'> = {
  0: 'info',
  1: 'primary',
  2: 'success',
  3: 'danger'
}

/** 轮询定时器句柄 */
let pollTimer: ReturnType<typeof setInterval> | undefined

/** 停止轮询并清空定时器句柄 */
function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = undefined
  }
}

/** 加载活动详情：AI 生成中则开启轮询，待确认状态则拉取草稿 */
async function load() {
  loading.value = true
  try {
    const d = await getActivityDetail(id)
    detail.value = d
    if (d.status === 1) {
      startPolling()
    } else {
      stopPolling()
      if (d.status === 5) {
        await loadDraft()
      }
    }
  } finally {
    loading.value = false
  }
}

/** AI 生成中：轮询详情，生成结束后加载待确认草稿 */
function startPolling() {
  if (pollTimer) return
  pollTimer = setInterval(async () => {
    try {
      const d = await getActivityDetail(id)
      detail.value = d
      if (d.status !== 1) {
        stopPolling()
        if (d.status === 5) {
          await loadDraft()
          ElMessage.success('AI 内容已生成，请预览并确认')
        }
      }
    } catch {
      // 轮询失败静默处理，下一轮重试
    }
  }, 3000)
}

/** 加载待确认草稿，并合并已选生成项、归一化任务负责人 */
async function loadDraft() {
  draftLoading.value = true
  try {
    draft.value = await getActivityDraft(id)
    if (draft.value.options) {
      options.value = { ...options.value, ...draft.value.options }
    }
    normalizeDraftAssignees()
  } finally {
    draftLoading.value = false
  }
}

/**
 * 草稿任务负责人归一化：ID 统一为字符串；只有 ID 匹配不到时按姓名回填；
 * 仍无法对应真实账号（如 AI 曾返回序号）则清空，让发起人重新选择，避免下拉框只显示数字。
 */
function normalizeDraftAssignees() {
  if (!userOptions.value.length) return
  draft.value?.tasks?.forEach((task) => {
    if (task.assigneeId !== undefined && task.assigneeId !== null) {
      task.assigneeId = String(task.assigneeId)
    }
    const matched =
      (task.assigneeId && userOptions.value.find((u) => u.id === task.assigneeId)) ||
      (task.assigneeName &&
        userOptions.value.find((u) => (u.nickname || u.username) === task.assigneeName))
    if (matched) {
      task.assigneeId = String(matched.id)
      task.assigneeName = matched.nickname || matched.username
    } else {
      task.assigneeId = undefined
    }
  })
}

/** 加载成员账号列表，已加载过则直接复用 */
async function loadUsers() {
  if (allUsers.value.length) return
  try {
    allUsers.value = await listUsers()
  } catch {
    // 错误提示已在拦截器统一弹出
  }
}

/** 打开 AI 生成内容配置弹窗，并准备成员候选项 */
function openOptions() {
  optionVisible.value = true
  loadUsers()
}

/** 触发 AI 生成（仅草稿/待确认状态可用） */
const onGenerate = debounce(async () => {
  if (generating.value) return
  if (checkedOptions.value.length === 0) {
    ElMessage.warning('请至少勾选一项需要 AI 生成的内容')
    return
  }
  generating.value = true
  try {
    await generateActivityContent(id, options.value)
    optionVisible.value = false
    ElMessage.success('AI 正在生成内容，请稍候...')
    if (detail.value) detail.value.status = 1
    startPolling()
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    generating.value = false
  }
}, 500)

/** 校验任务分工：每项任务必须填写标题与截止时间 */
function validateTasks(): boolean {
  const tasks = draft.value?.tasks ?? []
  for (let i = 0; i < tasks.length; i++) {
    const t = tasks[i]
    if (!t.title?.trim()) {
      ElMessage.warning(`第 ${i + 1} 项任务请填写任务标题`)
      return false
    }
    if (!t.deadline) {
      ElMessage.warning(`任务「${t.title}」请选择截止时间`)
      return false
    }
  }
  return true
}

/** 保存对草稿的编辑 */
const onSaveDraft = debounce(async () => {
  if (savingDraft.value || !draft.value) return
  if (!validateTasks()) return
  savingDraft.value = true
  try {
    await updateActivityDraft(id, draft.value)
    ElMessage.success('修改已保存')
  } finally {
    savingDraft.value = false
  }
}, 500)

/** 确认发布：先保存编辑，再正式发布任务/问卷等内容 */
const onPublish = debounce(async () => {
  if (publishing.value || !draft.value) return
  if (!validateTasks()) return
  try {
    await ElMessageBox.confirm(
      '确认发布该方案吗？确认后将正式发布任务分工、报名问卷、物料清单与定时提醒，且不可再修改草稿。',
      '确认发布',
      { type: 'warning' }
    )
  } catch {
    return
  }
  publishing.value = true
  try {
    await updateActivityDraft(id, draft.value)
    await publishActivity(id)
    ElMessage.success('内容已确认发布')
    draft.value = null
    await load()
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    publishing.value = false
  }
}, 500)

/** 任务负责人变更时同步昵称 */
function onAssigneeChange(task: TaskAssignDTO, value: string | number) {
  const userId = String(value)
  const user = userOptions.value.find((u) => u.id === userId)
  task.assigneeId = userId
  task.assigneeName = user ? user.nickname || user.username : ''
}

/** 问卷选项编辑：数组与分隔字符串互转，回填用顿号、解析兼容顿号与逗号 */
function optionsText(q: QuestionDraft): string {
  return (q.options ?? []).join('、')
}

function onOptionsTextChange(q: QuestionDraft, text: string) {
  q.options = text
    .split(/[、,，]/)
    .map((s) => s.trim())
    .filter(Boolean)
}

/** 草稿中追加一条空任务、空物料或空题目 */
function addTask() {
  draft.value?.tasks?.push({ title: '', description: '', assigneeName: '', deadline: '' })
}

function addMaterial() {
  draft.value?.materials?.push({ id: '', name: '', quantity: 1, unit: '', unitPrice: undefined, remark: '' })
}

function addQuestion() {
  draft.value?.questions?.push({ title: '', type: 'text', required: false, options: [] })
}

/* ===================== 报名问卷封面（草稿阶段直接设置，发布后带到问卷） ===================== */
const coverUploading = ref(false)

/** 上传并保存问卷封面：格式 JPG/PNG/WebP，大小 ≤5MB */
async function onDraftCoverChange(file: { raw?: File }) {
  const raw = file.raw
  if (!raw) return
  const ext = raw.name.includes('.') ? raw.name.split('.').pop()!.toLowerCase() : ''
  if (!['jpg', 'jpeg', 'png', 'webp'].includes(ext)) {
    ElMessage.error('仅支持 JPG、PNG、WebP 格式的图片')
    return
  }
  if (raw.size > 5 * 1024 * 1024) {
    ElMessage.error(`图片大小不能超过 5MB，当前 ${(raw.size / 1024 / 1024).toFixed(1)}MB`)
    return
  }
  coverUploading.value = true
  try {
    const res = await uploadFile(raw)
    if (draft.value) {
      draft.value.coverImage = res.url
      // 立即保存草稿，封面无需再点「保存修改」
      await updateActivityDraft(id, draft.value)
      ElMessage.success('问卷封面已设置')
    }
  } finally {
    coverUploading.value = false
  }
}

/** 删除问卷封面：清空字段并立即保存草稿 */
const removeDraftCover = debounce(async () => {
  if (!draft.value) return
  draft.value.coverImage = ''
  await updateActivityDraft(id, draft.value)
  ElMessage.success('问卷封面已删除')
}, 300)

/** 草稿中追加一条空提醒规则 */
function addReminder() {
  draft.value?.reminders?.push({ title: '', content: '', triggerTime: '' })
}

/** 触发生成复盘总结，成功后重新加载详情展示结构化结果 */
const onReview = debounce(async () => {
  if (reviewing.value) return
  reviewing.value = true
  try {
    const content = await generateReview(id)
    if (detail.value && content) detail.value.reviewContent = content
    ElMessage.success('复盘生成完成')
    await load()
  } finally {
    reviewing.value = false
  }
}, 500)

/** 确认分工：向被分配的成员发送站内消息 */
const onConfirmTasks = debounce(async () => {
  if (confirming.value) return
  try {
    await ElMessageBox.confirm(
      '确认当前任务分工吗？确认后将立即向各任务负责人发送消息通知。',
      '确认分工',
      { type: 'info' }
    )
  } catch {
    return
  }
  confirming.value = true
  try {
    const count = await confirmTasks(id)
    ElMessage.success(`分工已确认，已通知 ${count} 位成员`)
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    confirming.value = false
  }
}, 500)

/** 页面挂载：加载全部数据；从消息中心带 chat=1 跳转时自动展开讨论抽屉 */
onMounted(() => {
  loadAll()
  // 从消息中心点击「讨论消息」跳转过来时带 chat=1，自动展开讨论抽屉
  if (route.query.chat === '1') {
    chatVisible.value = true
  }
})

// 已在本页时再从消息中心点讨论消息，仅 query 变化不会触发 onMounted，这里补一次
watch(
  () => route.query.chat,
  (chat) => {
    if (chat === '1') {
      chatVisible.value = true
    }
  }
)
/** 离开页面时停止 AI 生成轮询，避免定时器泄漏 */
onUnmounted(stopPolling)

/* ===================== 报名人员看板 ===================== */
/** 跳转报名人员看板页 */
function goRegistration() {
  router.push({ name: 'activity-registration', params: { id } })
}

/* ===================== 活动资料 ===================== */
/** 跳转活动资料中心页 */
function goFiles() {
  router.push({ name: 'activity-files', params: { id } })
}

/* ===================== 活动文件（详情页内嵌，参与成员可上传/下载） ===================== */
/** 活动文件列表与加载状态 */
const activityFiles = ref<ActivityFileVO[]>([])
const fileLoading = ref(false)
/** 上传对话框状态与表单（含上传进度） */
const uploadVisible = ref(false)
const uploading = ref(false)
const uploadForm = ref<{ name: string; description: string; file?: File; percent: number }>({
  name: '',
  description: '',
  file: undefined,
  percent: 0
})
/** 各文件下载进度，键为文件 id */
const downloadPercents = ref<Record<string, number>>({})

/** 加载当前活动的文件列表 */
async function loadFiles() {
  fileLoading.value = true
  try {
    activityFiles.value = await listActivityFiles(id)
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    fileLoading.value = false
  }
}

/** 打开上传对话框并重置表单 */
function openUpload() {
  uploadForm.value = { name: '', description: '', file: undefined, percent: 0 }
  uploadVisible.value = true
}

/** 选择文件后记录原始文件，名称未填写时默认取原文件名 */
function onUploadFileChange(uploadItem: { raw?: File }) {
  const file = uploadItem.raw
  if (!file) {
    return
  }
  uploadForm.value.file = file
  // 默认用原始文件名作为「文件名称」，用户可修改但需保留扩展名
  if (!uploadForm.value.name) {
    uploadForm.value.name = file.name
  }
}

/** 自定义名称缺少扩展名时补上原文件扩展名，避免后端无法识别类型 */
function ensureExtension(name: string, original: string) {
  const dot = original.lastIndexOf('.')
  if (dot < 0 || name.includes('.')) {
    return name
  }
  return name + original.slice(dot)
}

/** 提交上传：校验必填项，按文件大小选择直传或分片上传，成功后刷新文件列表 */
const submitUpload = debounce(async () => {
  const form = uploadForm.value
  if (!form.file) {
    ElMessage.warning('请选择要上传的文件')
    return
  }
  if (!form.name.trim()) {
    ElMessage.warning('请填写文件名称')
    return
  }
  if (!form.description.trim()) {
    ElMessage.warning('请填写文件说明')
    return
  }
  uploading.value = true
  try {
    const name = ensureExtension(form.name.trim(), form.file.name)
    const description = form.description.trim()
    if (form.file.size > CHUNK_THRESHOLD) {
      await uploadChunked(form.file, {
        activityId: id,
        name,
        description,
        signal: new AbortController().signal,
        onProgress: (progress) => (form.percent = progress.percent)
      })
    } else {
      await uploadNamedFile({
        file: form.file,
        activityId: id,
        name,
        description,
        onProgress: (percent) => (form.percent = percent)
      })
    }
    ElMessage.success('文件上传成功，已同步给活动创建者和其他参与成员')
    uploadVisible.value = false
    await loadFiles()
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    uploading.value = false
  }
}, 500)

/** 下载文件：使用可续传下载器并实时更新该文件的进度，结束后清理进度记录 */
async function downloadFile(file: ActivityFileVO) {
  downloadPercents.value[file.id] = 0
  try {
    const download = new ResumableDownload(fileDownloadUrl(file.id), file.name, (loaded, total) => {
      downloadPercents.value[file.id] = total ? Math.round((loaded / total) * 100) : 0
    })
    const finished = await download.start()
    if (finished) {
      ElMessage.success(`${file.name} 下载完成`)
    }
  } catch (e) {
    ElMessage.error((e as Error).message || '下载失败，请稍后重试')
  } finally {
    delete downloadPercents.value[file.id]
  }
}

/** 删除文件：二次确认后调用接口并刷新列表 */
async function removeFile(file: ActivityFileVO) {
  try {
    await ElMessageBox.confirm(`确认删除「${file.name}」？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  try {
    await deleteActivityFile(file.id)
    ElMessage.success('文件已删除')
    await loadFiles()
  } catch {
    // 错误提示已在拦截器统一弹出（无权限时提示「普通成员只能删除自己上传的文件」）
  }
}

/** 字节数格式化为 MB / KB 展示 */
function formatSize(bytes: number) {
  if (bytes >= 1024 * 1024) {
    return `${(bytes / 1024 / 1024).toFixed(1)}MB`
  }
  return `${Math.round(bytes / 1024)}KB`
}

/* ===================== 活动事件记录 ===================== */
/** 事件记录列表、加载状态、表单弹窗与表单数据 */
const eventLogs = ref<ActivityEventLogVO[]>([])
const eventLoading = ref(false)
const eventFormVisible = ref(false)
/** 事件类型选项：标签、取值与对应标签颜色 */
const eventTypeOptions: {
  label: string
  value: number
  type: 'success' | 'info' | 'danger' | 'warning' | 'primary'
}[] = [
  { label: '普通事件', value: 1, type: 'info' },
  { label: '关键节点', value: 2, type: 'primary' },
  { label: '问题', value: 3, type: 'danger' },
  { label: '亮点', value: 4, type: 'success' }
]
const eventForm = ref({ eventType: 1, content: '', occurredAt: '' })

/** 加载活动事件记录 */
async function loadEventLogs() {
  eventLoading.value = true
  try {
    eventLogs.value = await listEventLogs(id)
  } finally {
    eventLoading.value = false
  }
}

/** 打开发起事件记录弹窗并重置表单 */
function openEventForm() {
  eventForm.value = { eventType: 1, content: '', occurredAt: '' }
  eventFormVisible.value = true
}

/** 提交事件记录：校验内容后保存并刷新列表 */
const submitEvent = debounce(async () => {
  if (!eventForm.value.content.trim()) {
    ElMessage.warning('请填写事件内容')
    return
  }
  try {
    await addEventLog(id, eventForm.value)
    ElMessage.success('事件已记录')
    eventFormVisible.value = false
    await loadEventLogs()
  } catch {
    // 错误已在拦截器处理
  }
}, 500)

/** 删除单条事件记录：二次确认后删除并刷新 */
const removeEvent = debounce(async (eid: string) => {
  try {
    await ElMessageBox.confirm('确认删除该事件记录？', '提示', { type: 'warning' })
  } catch {
    return
  }
  await deleteEventLog(id, eid)
  ElMessage.success('已删除')
  await loadEventLogs()
}, 500)

/** 按事件类型取值找出对应选项，用于渲染类型标签 */
const eventTypeTag = (t: number) => eventTypeOptions.find((o) => o.value === t)

// 活动已发布（含进行中/已完成）时展示事件记录与复盘
const showOpsPanel = computed(() => detail.value && (detail.value.status === 2 || detail.value.status === 3))

/* ===================== 定时提醒（创建者可自定义触发时间） ===================== */
/** 提醒列表、加载状态、行内编辑中的提醒 id 与编辑时间、保存中标记 */
const reminders = ref<ReminderVO[]>([])
const reminderLoading = ref(false)
const editingId = ref<string>('')
const editingTime = ref<string>('')
const savingReminder = ref(false)
/** 提醒状态码与文案、标签颜色的映射 */
const reminderStatusMap: Record<number, string> = { 0: '待触发', 1: '已发送', 2: '已取消', 3: '发送失败' }
const reminderStatusType: Record<number, 'warning' | 'success' | 'info' | 'danger'> = {
  0: 'warning',
  1: 'success',
  2: 'info',
  3: 'danger'
}
// 已发布（进行中/已完成）后展示提醒管理面板
const showReminderPanel = computed(() => detail.value && (detail.value.status === 2 || detail.value.status === 3))

/** 加载当前活动的定时提醒列表 */
async function loadReminders() {
  reminderLoading.value = true
  try {
    reminders.value = await listReminders(id)
  } finally {
    reminderLoading.value = false
  }
}

/** 进入某条提醒的时间编辑态，回填当前触发时间 */
function startEditReminder(row: ReminderVO) {
  editingId.value = row.id
  editingTime.value = row.triggerTime
}

/** 保存修改后的提醒触发时间，成功后退出编辑态并刷新列表 */
const saveReminderTime = debounce(async (row: ReminderVO) => {
  if (!editingTime.value) {
    ElMessage.warning('请选择触发时间')
    return
  }
  savingReminder.value = true
  try {
    await updateReminder(row.id, { triggerTime: editingTime.value })
    ElMessage.success('提醒时间已更新')
    editingId.value = ''
    await loadReminders()
  } finally {
    savingReminder.value = false
  }
}, 500)

/** 取消某条提醒：二次确认后调用接口并刷新列表 */
const onCancelReminder = debounce(async (row: ReminderVO) => {
  try {
    await ElMessageBox.confirm(`确认取消提醒「${row.title}」？`, '提示', { type: 'warning' })
  } catch {
    return
  }
  await cancelReminder(row.id)
  ElMessage.success('已取消提醒')
  await loadReminders()
}, 500)

/* ===================== 新增定时提醒（创建者自定义提醒对象与时间） ===================== */
/** 新增提醒弹窗状态、保存中标记与表单数据 */
const reminderDialogVisible = ref(false)
const reminderSaving = ref(false)
const reminderForm = ref<{ title: string; content: string; targetUserId: string; triggerTime: string }>({
  title: '',
  content: '',
  targetUserId: '',
  triggerTime: ''
})

/** 打开新增提醒弹窗：默认提醒创建者，时间默认沿用活动开始时间 */
function openReminderDialog() {
  const creatorId = String(detail.value?.creatorId ?? userStore.userInfo?.id ?? '')
  reminderForm.value = {
    title: detail.value ? `活动提醒：${detail.value.title}` : '',
    content: '',
    targetUserId: creatorId,
    triggerTime: detail.value?.startTime ?? ''
  }
  reminderDialogVisible.value = true
}

/** 提交新增提醒：校验标题与触发时间，补齐提醒对象昵称后创建并刷新列表 */
const saveReminder = debounce(async () => {
  if (!reminderForm.value.title.trim()) {
    ElMessage.warning('请填写提醒标题')
    return
  }
  if (!reminderForm.value.triggerTime) {
    ElMessage.warning('请选择提醒触发时间')
    return
  }
  reminderSaving.value = true
  try {
    const target = userOptions.value.find((u) => String(u.id) === reminderForm.value.targetUserId)
    await createReminder({
      activityId: id,
      title: reminderForm.value.title.trim(),
      content: reminderForm.value.content,
      targetUserId: reminderForm.value.targetUserId || undefined,
      targetUserName: target ? target.nickname || target.username : undefined,
      triggerTime: reminderForm.value.triggerTime
    })
    ElMessage.success('提醒已创建')
    reminderDialogVisible.value = false
    await loadReminders()
  } finally {
    reminderSaving.value = false
  }
}, 500)

/* ===================== 复盘结构化解析 ===================== */
/** 复盘内容的结构化形式：总结、亮点、问题与改进建议 */
interface ReviewStruct {
  summary: string
  highlights: string[]
  issues: string[]
  suggestions: string[]
}
/** 解析复盘 JSON；非 JSON 时整段作为总结，保证内容不丢失 */
const reviewStruct = computed<ReviewStruct | null>(() => {
  const raw = detail.value?.reviewContent
  if (!raw) return null
  try {
    const obj = JSON.parse(raw)
    return {
      summary: obj.summary || '',
      highlights: Array.isArray(obj.highlights) ? obj.highlights : [],
      issues: Array.isArray(obj.issues) ? obj.issues : [],
      suggestions: Array.isArray(obj.suggestions) ? obj.suggestions : []
    }
  } catch {
    return { summary: raw, highlights: [], issues: [], suggestions: [] }
  }
})

/** 页面初始化：依次加载成员、详情、文件，并按活动状态决定是否加载事件记录与提醒 */
async function loadAll() {
  // 先加载成员账号，草稿里的负责人才有下拉选项可映射（刷新页面后同样生效）
  await loadUsers()
  await load()
  await loadFiles()
  if (showOpsPanel.value) {
    loadEventLogs()
  }
  if (showReminderPanel.value) {
    loadReminders()
  }
}

</script>

<template>
  <div v-loading="loading">
    <!-- 活动概览卡片：标题栏操作区与基本信息 -->
    <el-card v-if="detail">
      <template #header>
        <!-- 标题与按活动状态、当前用户权限动态展示的操作按钮 -->
        <div class="detail__header">
          <h2>{{ detail.title }}</h2>
          <div>
            <el-button @click="chatVisible = true">讨论</el-button>
            <el-button @click="goFiles">活动资料</el-button>
            <el-button v-if="isCreator && detail.status === 0" type="primary" @click="openOptions">
              配置 AI 生成内容
            </el-button>
            <template v-if="isCreator && detail.status === 5">
              <el-button :loading="generating" @click="openOptions">重新生成</el-button>
              <el-button type="primary" :loading="savingDraft" @click="onSaveDraft">保存修改</el-button>
              <el-button type="success" :loading="publishing" @click="onPublish">确认发布</el-button>
            </template>
            <template v-if="isCreator && detail.status === 2">
              <el-button
                v-if="detail.tasks?.length"
                type="success"
                :loading="confirming"
                :disabled="!!detail.tasksNotified"
                @click="onConfirmTasks"
              >
                {{ detail.tasksNotified ? '已通知成员' : '确认分工并通知成员' }}
              </el-button>
              <el-button @click="goRegistration">报名人员看板</el-button>
              <el-button type="primary" :loading="reviewing" @click="onReview">生成复盘总结</el-button>
            </template>
            <template v-if="isCreator && detail.status === 3">
              <el-button @click="goRegistration">报名人员看板</el-button>
              <el-button type="primary" :loading="reviewing" @click="onReview">重新生成复盘</el-button>
            </template>
          </div>
        </div>
      </template>

      <!-- 状态提示条：AI 生成中、待确认、已取消，以及参与成员的权限说明 -->
      <el-alert
        v-if="detail.status === 1"
        type="info"
        :closable="false"
        show-icon
        title="AI 正在生成内容，请稍候..."
        style="margin-bottom: 16px"
      />
      <el-alert
        v-else-if="detail.status === 5"
        type="warning"
        :closable="false"
        show-icon
        title="AI 内容已生成，请预览并可直接编辑，确认发布后才会正式生效"
        style="margin-bottom: 16px"
      />
      <el-alert
        v-else-if="detail.status === 4"
        type="error"
        :closable="false"
        show-icon
        title="该活动已取消，关联报名问卷已自动截止"
        style="margin-bottom: 16px"
      />
      <el-alert
        v-if="!isCreator"
        type="info"
        :closable="false"
        show-icon
        title="你正在以参与成员身份查看该活动：可查看全部公开信息、下载与上传活动文件；编辑与发布等操作仅活动创建者可用。"
        style="margin-bottom: 16px"
      />

      <!-- 活动基本信息：创建者、描述、地点、时间与参与成员 -->
      <el-descriptions :column="2" border>
        <el-descriptions-item label="创建者">{{ detail.creatorName || '-' }}</el-descriptions-item>
        <el-descriptions-item label="描述">{{ detail.description }}</el-descriptions-item>
        <el-descriptions-item label="地点">{{ detail.location }}</el-descriptions-item>
        <el-descriptions-item label="开始时间">{{ detail.startTime ? formatDate(detail.startTime) : '-' }}</el-descriptions-item>
        <el-descriptions-item label="结束时间">{{ detail.endTime ? formatDate(detail.endTime) : '-' }}</el-descriptions-item>
        <el-descriptions-item label="预计人数">{{ detail.expectedCount ?? '-' }}</el-descriptions-item>
        <el-descriptions-item label="参与成员">
          <template v-if="detail.memberNames?.length">
            <el-tag v-for="name in detail.memberNames" :key="name" size="small" style="margin-right: 6px">
              {{ name }}
            </el-tag>
          </template>
          <span v-else>-</span>
        </el-descriptions-item>
      </el-descriptions>
    </el-card>

    <!-- 待确认：AI 生成内容预览与编辑 -->
    <template v-if="detail?.status === 5 && draft">
      <!-- 策划方案：AI 生成的整体流程与计划，可直接编辑 -->
      <el-card v-loading="draftLoading" style="margin-top: 16px">
        <template #header>策划方案（可编辑）</template>
        <el-input v-model="draft.planContent" type="textarea" :rows="6" placeholder="活动流程与任务完成计划" />
      </el-card>

      <!-- 活动介绍：勾选生成时展示，发布后同步到报名页 -->
      <el-card v-if="options.introduction" style="margin-top: 16px">
        <template #header>活动介绍（可编辑，发布后展示在报名页吸引参与者）</template>
        <el-input
          v-model="draft.introduction"
          type="textarea"
          :rows="5"
          placeholder="向参与者介绍活动是做什么的、有什么亮点和收获，200-400字为宜"
        />
      </el-card>

      <!-- 任务分工明细：可增删任务、修改负责人与截止时间 -->
      <el-card v-if="options.tasks" style="margin-top: 16px">
        <template #header>
          <div class="detail__header">
            <span>任务分工明细（可编辑）</span>
            <el-button link type="primary" @click="addTask">添加任务</el-button>
          </div>
        </template>
        <el-table :data="draft.tasks ?? []" border>
          <el-table-column label="任务内容" min-width="180">
            <template #default="{ row }">
              <el-input v-model="row.title" type="textarea" :autosize="{ minRows: 1, maxRows: 3 }" placeholder="任务标题" />
            </template>
          </el-table-column>
          <el-table-column label="交付要求" min-width="180">
            <template #default="{ row }">
              <el-input
                v-model="row.description"
                type="textarea"
                :autosize="{ minRows: 1, maxRows: 4 }"
                placeholder="交付要求"
              />
            </template>
          </el-table-column>
          <el-table-column label="负责人员" width="170">
            <template #default="{ row }">
              <el-select
                :model-value="row.assigneeId"
                placeholder="选择成员"
                style="width: 100%"
                @change="(v: string | number) => onAssigneeChange(row as TaskAssignDTO, v)"
              >
                <el-option
                  v-for="u in userOptions"
                  :key="u.id"
                  :label="u.nickname || u.username"
                  :value="u.id"
                />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="截止时间（必填）" width="190">
            <template #default="{ row }">
              <el-date-picker
                v-model="row.deadline"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                placeholder="截止时间"
                style="width: 100%"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="70" align="center">
            <template #default="{ $index }">
              <el-button link type="danger" @click="draft.tasks?.splice($index, 1)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <!-- 物料采购清单：可增删物料并编辑数量、单价与备注 -->
      <el-card v-if="options.materials" style="margin-top: 16px">
        <template #header>
          <div class="detail__header">
            <span>物料采购清单（可编辑）</span>
            <el-button link type="primary" @click="addMaterial">添加物料</el-button>
          </div>
        </template>
        <el-table :data="draft.materials ?? []" border>
          <el-table-column label="物料名称" min-width="150">
            <template #default="{ row }">
              <el-input v-model="row.name" placeholder="物料名称" />
            </template>
          </el-table-column>
          <el-table-column label="数量" width="110">
            <template #default="{ row }">
              <el-input-number v-model="row.quantity" :min="0" :controls="false" style="width: 100%" />
            </template>
          </el-table-column>
          <el-table-column label="单位" width="100">
            <template #default="{ row }">
              <el-input v-model="row.unit" placeholder="单位" />
            </template>
          </el-table-column>
          <el-table-column label="单价" width="120">
            <template #default="{ row }">
              <el-input-number v-model="row.unitPrice" :min="0" :precision="2" :controls="false" style="width: 100%" />
            </template>
          </el-table-column>
          <el-table-column label="备注" min-width="150">
            <template #default="{ row }">
              <el-input v-model="row.remark" type="textarea" :autosize="{ minRows: 1, maxRows: 3 }" placeholder="备注" />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="70" align="center">
            <template #default="{ $index }">
              <el-button link type="danger" @click="draft.materials?.splice($index, 1)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <!-- 报名问卷配置：设置封面与题目，题目类型、必填与选项均可编辑 -->
      <el-card v-if="options.questionnaire" style="margin-top: 16px">
        <template #header>
          <div class="detail__header">
            <span>报名问卷配置（可编辑）</span>
            <div>
              <el-upload
                :auto-upload="false"
                :show-file-list="false"
                accept=".jpg,.jpeg,.png,.webp"
                :on-change="onDraftCoverChange"
              >
                <el-button link type="primary" :loading="coverUploading">
                  {{ draft.coverImage ? '更换封面' : '设置问卷封面' }}
                </el-button>
              </el-upload>
              <el-button v-if="draft.coverImage" link type="danger" @click="removeDraftCover">删除封面</el-button>
              <el-button link type="primary" @click="addQuestion">添加题目</el-button>
            </div>
          </div>
        </template>
        <!-- 问卷封面预览：这里设置后，发布时会自动带到报名问卷 -->
        <div v-if="draft.coverImage" class="qcover">
          <el-image :src="draft.coverImage" fit="cover" class="qcover__img" />
          <span class="qcover__tip">问卷封面预览（参与者填写报名问卷时展示）</span>
        </div>
        <el-table :data="draft.questions ?? []" border>
          <el-table-column label="题目" min-width="180">
            <template #default="{ row }">
              <el-input v-model="row.title" type="textarea" :autosize="{ minRows: 1, maxRows: 4 }" placeholder="题目" />
            </template>
          </el-table-column>
          <el-table-column label="类型" width="130">
            <template #default="{ row }">
              <el-select v-model="row.type" style="width: 100%">
                <el-option label="单选" value="single" />
                <el-option label="多选" value="multiple" />
                <el-option label="填空" value="text" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="是否必填" width="100" align="center">
            <template #default="{ row }">
              <el-switch v-model="row.required" />
            </template>
          </el-table-column>
          <el-table-column label="选项（顿号分隔）" min-width="180">
            <template #default="{ row }">
              <el-input
                :model-value="optionsText(row as QuestionDraft)"
                type="textarea"
                :autosize="{ minRows: 1, maxRows: 4 }"
                placeholder="选项一、选项二"
                :disabled="row.type === 'text'"
                @update:model-value="(v: string) => onOptionsTextChange(row as QuestionDraft, v)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="70" align="center">
            <template #default="{ $index }">
              <el-button link type="danger" @click="draft.questions?.splice($index, 1)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <!-- 定时提醒规则：可增删提醒并设置触发时间 -->
      <el-card v-if="options.reminders" style="margin-top: 16px">
        <template #header>
          <div class="detail__header">
            <span>定时提醒规则（可编辑）</span>
            <el-button link type="primary" @click="addReminder">添加提醒</el-button>
          </div>
        </template>
        <el-table :data="draft.reminders ?? []" border>
          <el-table-column label="提醒标题" min-width="150">
            <template #default="{ row }">
              <el-input v-model="row.title" placeholder="提醒标题" />
            </template>
          </el-table-column>
          <el-table-column label="提醒内容" min-width="200">
            <template #default="{ row }">
              <el-input v-model="row.content" type="textarea" :autosize="{ minRows: 1, maxRows: 4 }" placeholder="提醒内容" />
            </template>
          </el-table-column>
          <el-table-column label="触发时间" width="190">
            <template #default="{ row }">
              <el-date-picker
                v-model="row.triggerTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                placeholder="触发时间"
                style="width: 100%"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="70" align="center">
            <template #default="{ $index }">
              <el-button link type="danger" @click="draft.reminders?.splice($index, 1)">删除</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>

    <!-- 已发布：只读展示 -->
    <!-- 活动介绍：发布后只读展示给报名参与者 -->
    <el-card v-if="detail?.introduction && detail?.status !== 5" style="margin-top: 16px">
      <template #header>活动介绍（展示给报名参与者）</template>
      <div style="white-space: pre-wrap; line-height: 1.8">{{ detail.introduction }}</div>
    </el-card>

    <!-- AI 策划方案：发布后只读展示 -->
    <el-card v-if="detail?.planContent && detail?.status !== 5" style="margin-top: 16px">
      <template #header>AI 策划方案</template>
      <div style="white-space: pre-wrap">{{ detail.planContent }}</div>
    </el-card>

    <!-- 物料清单：发布后只读展示 -->
    <el-card v-if="detail?.materials?.length && detail?.status !== 5" style="margin-top: 16px">
      <template #header>物料清单</template>
      <el-table :data="detail.materials" border>
        <el-table-column prop="name" label="物料" />
        <el-table-column prop="quantity" label="数量" width="100" />
        <el-table-column prop="unit" label="单位" width="80" />
        <el-table-column prop="unitPrice" label="单价" width="100" />
        <el-table-column prop="remark" label="备注" />
      </el-table>
    </el-card>

    <!-- 任务分工：发布后只读展示任务状态与负责人 -->
    <el-card v-if="detail?.tasks?.length && detail?.status !== 5" style="margin-top: 16px">
      <template #header>任务分工</template>
      <el-table :data="detail.tasks" border>
        <el-table-column prop="title" label="任务" min-width="140" />
        <el-table-column prop="description" label="交付要求" min-width="180" />
        <el-table-column prop="assigneeName" label="负责人" width="100" />
        <el-table-column label="截止时间" width="170">
          <template #default="{ row }">{{ row.deadline ? formatDate(row.deadline) : '-' }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="taskStatusType[row.status]">{{ taskStatusMap[row.status] }}</el-tag>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 定时提醒：已发布后展示，创建者可自定义待触发提醒的时间或取消 -->
    <el-card v-if="showReminderPanel" style="margin-top: 16px" v-loading="reminderLoading">
      <template #header>
        <div class="detail__header">
          <span>定时提醒（{{ reminders.length }}）</span>
          <div>
            <el-button v-if="isCreator" link type="primary" @click="openReminderDialog">添加提醒</el-button>
            <el-button link type="primary" @click="loadReminders">刷新</el-button>
          </div>
        </div>
      </template>
      <el-table :data="reminders" border>
        <el-table-column prop="title" label="提醒标题" min-width="150" />
        <el-table-column prop="content" label="提醒内容" min-width="200" show-overflow-tooltip />
        <el-table-column prop="targetUserName" label="提醒对象" width="110" />
        <el-table-column label="触发时间" width="200">
          <template #default="{ row }">
            <el-date-picker
              v-if="isCreator && row.status === 0 && editingId === row.id"
              v-model="editingTime"
              type="datetime"
              value-format="YYYY-MM-DD HH:mm:ss"
              style="width: 100%"
            />
            <span v-else>{{ formatDate(row.triggerTime) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }">
            <el-tag :type="reminderStatusType[row.status]" size="small">{{ reminderStatusMap[row.status] }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column v-if="isCreator" label="操作" width="160" align="center">
          <template #default="{ row }">
            <template v-if="row.status === 0">
              <el-button v-if="editingId !== row.id" link type="primary" @click="startEditReminder(row as ReminderVO)">修改时间</el-button>
              <el-button v-else link type="success" :loading="savingReminder" @click="saveReminderTime(row as ReminderVO)">保存</el-button>
              <el-button link type="danger" @click="onCancelReminder(row as ReminderVO)">取消</el-button>
            </template>
            <span v-else>-</span>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!reminderLoading && !reminders.length" description="暂无定时提醒" :image-size="80" />
    </el-card>

    <!-- 新增定时提醒弹窗：创建者自定义提醒对象、时间与内容 -->
    <el-dialog v-model="reminderDialogVisible" title="添加定时提醒" width="520px">
      <el-form label-width="90px">
        <el-form-item label="提醒标题" required>
          <el-input v-model="reminderForm.title" maxlength="64" show-word-limit placeholder="例如：活动开始前提醒" />
        </el-form-item>
        <el-form-item label="提醒对象">
          <el-select v-model="reminderForm.targetUserId" placeholder="默认提醒自己" clearable style="width: 100%">
            <el-option
              v-for="u in userOptions"
              :key="u.id"
              :label="u.nickname || u.username"
              :value="String(u.id)"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="提醒时间" required>
          <el-date-picker
            v-model="reminderForm.triggerTime"
            type="datetime"
            value-format="YYYY-MM-DD HH:mm:ss"
            placeholder="选择提醒触发时间"
            style="width: 100%"
          />
        </el-form-item>
        <el-form-item label="提醒内容">
          <el-input
            v-model="reminderForm.content"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="提醒内容（可选）"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="reminderDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="reminderSaving" @click="saveReminder">确定</el-button>
      </template>
    </el-dialog>

    <!-- 活动文件：参与成员可查看/下载全部文件，并可上传自己的文件 -->
    <el-card style="margin-top: 16px">
      <template #header>
        <div class="detail__header">
          <span>活动文件（{{ activityFiles.length }}）</span>
          <div>
            <el-button size="small" @click="goFiles">进入资料中心</el-button>
            <el-button type="primary" size="small" @click="openUpload">上传文件</el-button>
          </div>
        </div>
      </template>
      <el-table v-loading="fileLoading" :data="activityFiles" border>
        <el-table-column prop="name" label="文件名" min-width="180" />
        <el-table-column label="文件说明" min-width="200">
          <template #default="{ row }">{{ row.description || '-' }}</template>
        </el-table-column>
        <el-table-column label="大小" width="90">
          <template #default="{ row }">{{ formatSize(row.size) }}</template>
        </el-table-column>
        <el-table-column prop="uploaderName" label="上传人" width="100" />
        <el-table-column label="上传时间" width="165">
          <template #default="{ row }">{{ formatDate(row.createTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="170" align="center">
          <template #default="{ row }">
            <template v-if="downloadPercents[row.id] !== undefined">
              <el-progress
                :percentage="downloadPercents[row.id]"
                :stroke-width="8"
                style="width: 90px; display: inline-block"
              />
            </template>
            <el-button v-else link type="primary" @click="downloadFile(row as ActivityFileVO)">下载</el-button>
            <el-button v-if="row.canDelete" link type="danger" @click="removeFile(row as ActivityFileVO)">
              删除
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty
        v-if="!fileLoading && !activityFiles.length"
        description="还没有活动文件，上传第一个文件吧"
        :image-size="80"
      />
    </el-card>

    <!-- 活动事件记录（已发布后可记录，用于 AI 复盘） -->
    <el-card v-if="showOpsPanel" style="margin-top: 16px">
      <template #header>
        <div class="detail__header">
          <span>活动事件记录（关键节点 / 亮点 / 问题，将用于 AI 复盘）</span>
          <el-button v-if="isCreator" type="primary" size="small" @click="openEventForm">记录事件</el-button>
        </div>
      </template>
      <el-table v-loading="eventLoading" :data="eventLogs" border>
        <el-table-column label="类型" width="110" align="center">
          <template #default="{ row }">
            <el-tag :type="eventTypeTag(row.eventType)?.type ?? 'info'">
              {{ eventTypeTag(row.eventType)?.label ?? '普通事件' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="content" label="事件内容" min-width="280" />
        <el-table-column label="发生时间" width="170">
          <template #default="{ row }">{{ row.occurredAt ? formatDate(row.occurredAt) : '-' }}</template>
        </el-table-column>
        <el-table-column prop="recorderName" label="记录人" width="120" />
        <el-table-column v-if="isCreator" label="操作" width="80" align="center">
          <template #default="{ row }">
            <el-button link type="danger" @click="removeEvent(row.id)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-if="!eventLoading && !eventLogs.length" description="暂无事件记录，点击右上角记录" :image-size="80" />
    </el-card>

    <!-- 复盘总结（结构化展示） -->
    <el-card v-if="reviewStruct" style="margin-top: 16px">
      <template #header>复盘总结</template>
      <el-alert
        v-if="reviewStruct.summary"
        :title="reviewStruct.summary"
        type="info"
        :closable="false"
        show-icon
        style="margin-bottom: 16px"
      />
      <el-row :gutter="16">
        <el-col :span="8" v-if="reviewStruct.highlights.length">
          <div class="review-block">
            <div class="review-block__title">
              <el-tag type="success">亮点</el-tag>
            </div>
            <ul class="review-list">
              <li v-for="(h, i) in reviewStruct.highlights" :key="`h${i}`">{{ h }}</li>
            </ul>
          </div>
        </el-col>
        <el-col :span="8" v-if="reviewStruct.issues.length">
          <div class="review-block">
            <div class="review-block__title">
              <el-tag type="danger">问题</el-tag>
            </div>
            <ul class="review-list">
              <li v-for="(it, i) in reviewStruct.issues" :key="`i${i}`">{{ it }}</li>
            </ul>
          </div>
        </el-col>
        <el-col :span="8" v-if="reviewStruct.suggestions.length">
          <div class="review-block">
            <div class="review-block__title">
              <el-tag type="warning">改进建议</el-tag>
            </div>
            <ul class="review-list">
              <li v-for="(s, i) in reviewStruct.suggestions" :key="`s${i}`">{{ s }}</li>
            </ul>
          </div>
        </el-col>
      </el-row>
    </el-card>
  </div>

  <!-- 活动讨论（实时聊天） -->
  <el-drawer v-model="chatVisible" title="活动讨论" size="420px" destroy-on-close>
    <ActivityChat v-if="chatVisible" :activity-id="id" />
  </el-drawer>

  <!-- 事件记录表单 -->
  <el-dialog v-model="eventFormVisible" title="记录活动事件" width="520px">
    <el-form label-width="80px">
      <el-form-item label="事件类型">
        <el-select v-model="eventForm.eventType" style="width: 100%">
          <el-option v-for="o in eventTypeOptions" :key="o.value" :label="o.label" :value="o.value" />
        </el-select>
      </el-form-item>
      <el-form-item label="发生时间">
        <el-date-picker
          v-model="eventForm.occurredAt"
          type="datetime"
          value-format="YYYY-MM-DD HH:mm:ss"
          placeholder="默认当前时间"
          style="width: 100%"
        />
      </el-form-item>
      <el-form-item label="事件内容">
        <el-input v-model="eventForm.content" type="textarea" :rows="4" placeholder="描述事件、问题或亮点..." />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="eventFormVisible = false">取消</el-button>
      <el-button type="primary" @click="submitEvent">保存</el-button>
    </template>
  </el-dialog>

  <!-- 上传活动文件 -->
  <el-dialog v-model="uploadVisible" title="上传活动文件" width="540px">
    <el-form label-width="80px">
      <el-form-item label="选择文件" required>
        <el-upload
          drag
          :auto-upload="false"
          :show-file-list="true"
          :on-change="onUploadFileChange"
          accept=".pdf,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.csv,.txt,.md,.zip,.jpg,.jpeg,.png,.webp,.gif,.mp4,.mov"
          style="width: 100%"
        >
          <el-icon class="upload-icon"><UploadFilled /></el-icon>
          <div class="upload-text">点击或拖拽文件到这里</div>
          <div class="upload-hint">支持 PDF / Word / Excel / PPT / 图片 / 压缩包等；大于 5MB 自动分片上传</div>
        </el-upload>
      </el-form-item>
      <el-form-item label="文件名称" required>
        <el-input v-model="uploadForm.name" placeholder="默认取原始文件名，可修改（请保留扩展名）" />
      </el-form-item>
      <el-form-item label="文件说明" required>
        <el-input
          v-model="uploadForm.description"
          type="textarea"
          :rows="3"
          maxlength="500"
          show-word-limit
          placeholder="简要说明文件用途，便于创建者和其他成员了解"
        />
      </el-form-item>
      <el-progress v-if="uploading" :percentage="uploadForm.percent" :stroke-width="10" />
    </el-form>
    <template #footer>
      <el-button :disabled="uploading" @click="uploadVisible = false">取消</el-button>
      <el-button type="primary" :loading="uploading" @click="submitUpload">上传</el-button>
    </template>
  </el-dialog>

  <!-- AI 生成内容配置表 -->
  <el-dialog v-model="optionVisible" title="AI 生成内容配置" width="480px">
    <div class="option-tip">请勾选需要 AI 自动生成的活动内容（可多选）：</div>
    <el-checkbox-group v-model="checkedOptions" class="option-group">
      <el-checkbox label="tasks">任务分工明细</el-checkbox>
      <el-checkbox label="materials">物料采购清单</el-checkbox>
      <el-checkbox label="questionnaire">报名问卷配置</el-checkbox>
      <el-checkbox label="reminders">定时提醒规则</el-checkbox>
      <el-checkbox label="introduction">活动介绍（展示给报名参与者）</el-checkbox>
    </el-checkbox-group>
    <template #footer>
      <el-button @click="optionVisible = false">取消</el-button>
      <el-button type="primary" :loading="generating" @click="onGenerate">开始生成</el-button>
    </template>
  </el-dialog>
</template>

<style scoped lang="scss">
/* 卡片头部：左右内容两端对齐，复用于各区块标题栏 */
.detail__header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

/* 问卷封面预览：固定尺寸，超出裁剪，避免撑开卡片 */
.qcover {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;

  &__img {
    width: 180px;
    height: 100px;
    border-radius: 4px;
    display: block;
    flex: none;
  }

  &__tip {
    color: var(--el-text-color-secondary);
    font-size: 12px;
  }
}

/* 草稿表格中的长文本：换行展示 + 纵向滚动，避免内容被裁切成一截 */
:deep(.el-table .el-textarea__inner) {
  line-height: 1.5;
  word-break: break-all;
  white-space: pre-wrap;
}

/* AI 生成项说明文案 */
.option-tip {
  margin-bottom: 12px;
  color: var(--el-text-color-regular);
}

/* 生成项勾选组：纵向排列，间距统一 */
.option-group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

/* 复盘分区标题与条目列表 */
.review-block__title {
  margin-bottom: 8px;
}

.review-list {
  margin: 0;
  padding-left: 18px;
  color: var(--el-text-color-regular);
  line-height: 1.8;
}

/* 上传对话框拖拽区：图标、主文案与格式说明 */
.upload-icon {
  font-size: 36px;
  color: var(--el-color-primary);
  margin-bottom: 6px;
}

.upload-text {
  color: var(--el-text-color-regular);
}

.upload-hint {
  margin-top: 6px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
