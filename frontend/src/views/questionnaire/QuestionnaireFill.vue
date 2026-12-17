<!-- 问卷填写页：渲染题目、校验并提交报名问卷 -->
<script setup lang="ts">
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  getQuestionnaireById,
  getMyResponse,
  submitResponse,
  likeQuestionnaire,
  unlikeQuestionnaire
} from '@/api/questionnaire'
import { reportBehavior } from '@/api/behavior'
import type { QuestionnaireResponseVO, QuestionnaireVO } from '@/types'
import { debounce, formatDate } from '@/utils'

/** 题目结构：标题、题型（单选/多选/填空）、是否必答与选项 */
interface Question {
  title: string
  type: 'single' | 'multiple' | 'text'
  required?: boolean
  options?: string[]
}

/** 当前路由：问卷 id 决定加载哪份报名问卷 */
const route = useRoute()
const router = useRouter()
/** 问卷 id */
const id = String(route.params.id)
/** 问卷详情 */
const detail = ref<QuestionnaireVO | null>(null)
const loading = ref(false)
const submitting = ref(false)
/** 是否已提交成功，用于展示结果页 */
const submitted = ref(false)
// value: 单选/填空为 string，多选为 string[]
const answers = ref<Record<number, any>>({})
/** 我已提交的答卷：非空表示已报名，表单进入「修改报名信息」模式 */
const myResponse = ref<QuestionnaireResponseVO | null>(null)
/** 是否已报名（决定按钮文案与提交后的提示） */
const isUpdate = computed(() => !!myResponse.value)
/** 是否为活动反馈问卷（type=2），文案需与报名问卷区分 */
const isFeedback = computed(() => detail.value?.type === 2)
/** 提交按钮文案：反馈问卷用“提交反馈” */
const submitLabel = computed(() => (isFeedback.value ? '提交反馈' : '提交报名'))
/** 已填写时的按钮文案：反馈问卷用“更新反馈内容” */
const updateLabel = computed(() => (isFeedback.value ? '更新反馈内容' : '更新报名信息'))

/** 解析后端存储的题目 JSON，异常或格式不符时返回空列表 */
const questions = computed<Question[]>(() => {
  if (!detail.value?.questions) return []
  try {
    const parsed = JSON.parse(detail.value.questions)
    return Array.isArray(parsed) ? parsed : []
  } catch {
    return []
  }
})

/**
 * 活动是否已截止（结束时间已到）：仅限制报名问卷（type=1）。
 * 活动反馈问卷（type=2）本身就是活动结束后才发放，不能套用该限制。
 */
const expired = computed(() => {
  if (detail.value?.type !== 1 || !detail.value?.endTime) return false
  return new Date(detail.value.endTime).getTime() <= Date.now()
})

/** 加载问卷详情（含所属活动信息与点赞状态） */
async function load() {
  loading.value = true
  try {
    detail.value = await getQuestionnaireById(id)
  } finally {
    loading.value = false
  }
}

/**
 * 拉取我在该问卷下已提交的答卷并回显到表单。
 *
 * 未报名时接口返回 null，表单保持空白；已报名时按题目标题把历史答案填回对应下标，
 * 用户就能看到自己填过的内容并直接修改。
 */
async function loadMyResponse() {
  try {
    const mine = await getMyResponse(id)
    myResponse.value = mine
    if (!mine?.answer) return
    const saved = JSON.parse(mine.answer) as { question: string; answer: unknown }[]
    if (!Array.isArray(saved)) return
    const draft: Record<number, any> = {}
    questions.value.forEach((q, i) => {
      // 按题目标题匹配：历史答卷可能是旧格式，匹配不到就保持空值
      const hit = saved.find((item) => item.question === q.title)
      if (hit) draft[i] = hit.answer
    })
    answers.value = draft
  } catch {
    // 未报名或接口异常时保持空白表单，不影响正常填写
  }
}

/** 提交报名：逐题校验必答项，序列化答案后提交，成功后切换为结果视图 */
async function doSubmit() {
  if (submitting.value) return
  // 必填校验
  for (let i = 0; i < questions.value.length; i++) {
    const q = questions.value[i]
    if (q.required) {
      const v = answers.value[i]
      if (v === undefined || v === '' || (Array.isArray(v) && v.length === 0)) {
        ElMessage.warning(`第 ${i + 1} 题「${q.title}」为必答题`)
        return
      }
    }
  }
  submitting.value = true
  try {
    const payload = questions.value.map((q, i) => ({ question: q.title, answer: answers.value[i] ?? '' }))
    await submitResponse(id, JSON.stringify(payload))
    submitted.value = true
    ElMessage.success(
      isUpdate.value
        ? isFeedback.value
          ? '反馈内容已更新'
          : '报名信息已更新'
        : isFeedback.value
          ? '提交成功，感谢反馈'
          : '提交成功，感谢参与'
    )
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    submitting.value = false
  }
}

/** 提交入口，防抖 300ms 避免重复点击重复提交 */
const onSubmit = debounce(doSubmit, 300)

/** 点赞 / 取消点赞：点赞行为由后端一并上报 Kafka，进入推荐计算 */
const liking = ref(false)

/** 点赞切换：请求成功后本地同步点赞状态与数量 */
async function toggleLike() {
  if (!detail.value || liking.value) return
  liking.value = true
  const target = detail.value
  try {
    if (target.liked) {
      await unlikeQuestionnaire(target.id)
      target.liked = false
      target.likeCount = Math.max((target.likeCount ?? 1) - 1, 0)
    } else {
      await likeQuestionnaire(target.id)
      target.liked = true
      target.likeCount = (target.likeCount ?? 0) + 1
    }
  } catch {
    // 错误提示已在拦截器统一弹出
  } finally {
    liking.value = false
  }
}

/** 进入页面时间：离开时上报停留时长，供 Flink 计算兴趣得分 */
const enterAt = Date.now()

/** 离开页面时上报浏览时长，停留不足 3 秒视为无参考价值不上报 */
onBeforeUnmount(() => {
  if (!detail.value) return
  const seconds = Math.round((Date.now() - enterAt) / 1000)
  // 过短的停留无参考价值，不上报
  if (seconds < 3) return
  reportBehavior({ questionnaireId: detail.value.id, type: 'view', durationSeconds: seconds }).catch(() => {})
})

/** 首次挂载时先加载问卷详情，再回显我的答卷（已报名则进入修改模式） */
onMounted(async () => {
  await load()
  await loadMyResponse()
})
</script>

<template>
  <div v-loading="loading" class="fill">
    <div v-if="detail" class="fill__wrap">
      <!-- 返回固定在左上，与全站交互位置保持一致 -->
      <el-button link class="page-back" @click="router.push('/questionnaires')">
        <el-icon><ArrowLeft /></el-icon>
        返回报名问卷
      </el-button>

      <el-card class="fill__card">
        <!-- 问卷封面：发布时由创建者设置，未设置则不展示 -->
        <el-image v-if="detail.coverImage" :src="detail.coverImage" fit="cover" class="fill__cover" />

        <!-- 活动信息：活动名称是本页主标题，视觉层级最高 -->
        <div class="fill__activity">
          <div class="fill__activity-head">
            <h1 class="fill__activity-title">{{ detail.activityTitle || detail.title }}</h1>
            <!-- 活动属性标签：发布后报名页展示 -->
            <el-tag v-if="detail.activityTagName" size="small" effect="plain">
              {{ detail.activityTagName }}
            </el-tag>
          </div>
          <div class="fill__activity-meta">
            <span v-if="detail.startTime || detail.endTime" class="fill__meta-item">
              <el-icon><Clock /></el-icon>
              {{ detail.startTime ? formatDate(detail.startTime) : '-' }} ~
              {{ detail.endTime ? formatDate(detail.endTime) : '-' }}
            </span>
            <span v-if="detail.location" class="fill__meta-item">
              <el-icon><Location /></el-icon>
              {{ detail.location }}
            </span>
          </div>
          <p v-if="detail.introduction" class="fill__activity-intro">{{ detail.introduction }}</p>
        </div>

        <!-- 报名问卷：问卷标题作为活动下的说明，不再占用主标题位置 -->
        <div class="fill__header">
          <div class="fill__title-row">
            <div class="fill__title-main">
              <div v-if="detail.activityTitle" class="fill__form-name">报名问卷：{{ detail.title }}</div>
              <p v-if="detail.description" class="fill__desc">{{ detail.description }}</p>
            </div>
            <!-- 点赞：参与者对感兴趣的活动点赞，可提升同类活动的推荐排序 -->
            <el-button
              round
              size="small"
              :type="detail.liked ? 'danger' : 'default'"
              :loading="liking"
              @click="toggleLike"
            >
              <el-icon v-if="detail.liked"><StarFilled /></el-icon>
              <el-icon v-else><Star /></el-icon>
              {{ detail.liked ? '已点赞' : '点赞' }} {{ detail.likeCount ?? 0 }}
            </el-button>
          </div>
          <el-tag v-if="expired" type="danger">活动已截止，无法报名</el-tag>
          <el-tag v-else-if="detail.status !== 1" type="info">该问卷未发布或已截止</el-tag>
        </div>

        <!-- 提交结果：成功提示，替代原有表单 -->
        <template v-if="submitted">
          <el-result
            icon="success"
            :title="isUpdate ? (isFeedback ? '反馈内容已更新' : '报名信息已更新') : '提交成功'"
            :sub-title="
              isUpdate
                ? isFeedback
                  ? '你可以随时重新打开本问卷查看并修改反馈内容。'
                  : '你可以随时重新打开本问卷查看并修改报名信息。'
                : isFeedback
                  ? '感谢你的反馈！'
                  : '感谢你的参与！'
            "
          />
        </template>
        <!-- 答题表单：按题型渲染单选、多选或填空题，未发布或已截止时整体禁用 -->
        <template v-else>
          <!-- 已报名时提示内容已回显，避免用户误以为要重新填一遍 -->
          <el-alert
            v-if="isUpdate"
            type="info"
            show-icon
            :closable="false"
            :title="
              isFeedback
                ? '你已填写过该反馈问卷，下方已回显你填写的内容，修改后点击「更新反馈内容」保存即可。'
                : '你已报名该问卷，下方已回显你填写的内容，修改后点击「更新报名信息」保存即可。'
            "
            class="fill__tip"
          />
          <el-form label-position="top" :disabled="detail.status !== 1 || expired">
            <el-form-item
              v-for="(q, i) in questions"
              :key="i"
              :label="`${i + 1}. ${q.title}${q.required ? '（必答）' : ''}`"
              :required="q.required"
            >
              <el-radio-group v-if="q.type === 'single'" v-model="answers[i]">
                <el-radio v-for="opt in q.options ?? []" :key="opt" :value="opt">{{ opt }}</el-radio>
              </el-radio-group>
              <el-checkbox-group v-else-if="q.type === 'multiple'" v-model="answers[i]">
                <el-checkbox v-for="opt in q.options ?? []" :key="opt" :value="opt">{{ opt }}</el-checkbox>
              </el-checkbox-group>
              <el-input v-else v-model="answers[i]" type="textarea" :rows="3" placeholder="请输入" />
            </el-form-item>

            <el-empty v-if="!questions.length" description="暂无题目" />

            <!-- 确认类按钮统一放在右下角 -->
            <el-form-item v-if="questions.length && detail.status === 1 && !expired">
              <div class="fill__submit-row">
                <el-button type="primary" :loading="submitting" @click="onSubmit">
                  {{ isUpdate ? updateLabel : submitLabel }}
                </el-button>
              </div>
            </el-form-item>
          </el-form>
        </template>
      </el-card>
    </div>
  </div>
</template>

<style scoped lang="scss">
/* 已报名提示条：与下方表单拉开间距 */
.fill__tip {
  margin-bottom: 16px;
}

/* 填写页容器：内容居中，限制最大宽度保证阅读舒适 */
.fill {
  display: flex;
  justify-content: center;

  &__wrap {
    width: 720px;
    max-width: 100%;
  }

  &__card {
    width: 100%;
  }

  &__cover {
    width: 100%;
    height: 240px;
    border-radius: var(--app-radius-sm);
    display: block;
    margin-bottom: 20px;
  }

  /* 活动信息区：与下方问卷题目用分隔线区分层次 */
  &__activity {
    padding-bottom: 16px;
    margin-bottom: 16px;
    border-bottom: 1px solid var(--app-color-border);
  }

  &__activity-head {
    display: flex;
    align-items: flex-start;
    flex-wrap: wrap;
    gap: 10px;
  }

  &__activity-title {
    margin: 0;
    font-size: var(--app-font-display);
    font-weight: 700;
    line-height: 1.35;
    color: var(--el-text-color-primary);
  }

  &__activity-meta {
    display: flex;
    flex-wrap: wrap;
    gap: 16px;
    margin-top: 10px;
    color: var(--app-color-muted);
    font-size: 13px;
  }

  &__meta-item {
    display: inline-flex;
    align-items: center;
    gap: 4px;
  }

  &__activity-intro {
    margin: 12px 0 0;
    color: var(--el-text-color-regular);
    line-height: 1.7;
    white-space: pre-wrap;
  }

  /* 问卷标题区：标题、描述与点赞按钮 */
  &__header {
    margin-bottom: 16px;
  }

  &__title-row {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 12px;
  }

  &__title-main {
    min-width: 0;
  }

  &__form-name {
    font-size: var(--app-font-title);
    font-weight: 600;
    color: var(--el-text-color-primary);
  }

  &__desc {
    margin: 4px 0 0;
    color: var(--app-color-muted);
    font-size: 13px;
  }

  /* 提交按钮行：右对齐 */
  &__submit-row {
    width: 100%;
    display: flex;
    justify-content: flex-end;
  }
}
</style>
