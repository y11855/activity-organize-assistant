<!-- 活动群聊组件：拉取历史消息 + WebSocket 实时收发 -->
<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref } from 'vue'
import { listChatMessages, sendChatMessage } from '@/api/chat'
import { useUserStore } from '@/stores'
import type { ChatMessageVO } from '@/types'

// 当前活动 ID：同时用于拉取历史消息与建立 WebSocket 连接
const props = defineProps<{ activityId: string }>()

const userStore = useUserStore()
// 消息列表，历史消息与 WebSocket 实时消息合并展示
const messages = ref<ChatMessageVO[]>([])
const input = ref('')
const sending = ref(false)
// 连接状态，用于顶部提示「实时连接中」或「连接中」
const connected = ref(false)
// 消息列表容器引用，用于发送后自动滚动到底部
const listRef = ref<HTMLDivElement>()

// WebSocket 实例与重连定时器；closed 标记组件已卸载，避免卸载后继续重连
let socket: WebSocket | null = null
let retryTimer: number | undefined
let closed = false

function scrollToBottom() {
  nextTick(() => {
    if (listRef.value) {
      listRef.value.scrollTop = listRef.value.scrollHeight
    }
  })
}

/** 按消息 ID 去重：本人发送的消息会同时来自接口返回和 WebSocket 广播 */
function append(message: ChatMessageVO) {
  if (messages.value.some((item) => item.id === message.id)) {
    return
  }
  messages.value.push(message)
  scrollToBottom()
}

/** 拉取当前活动的历史消息并定位到底部 */
async function loadHistory() {
  try {
    messages.value = await listChatMessages(props.activityId)
    scrollToBottom()
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}

/** 建立 WebSocket 连接；断线后 5 秒自动重连，组件卸载后不再重连 */
function connect() {
  if (closed) {
    return
  }
  const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
  socket = new WebSocket(
    `${protocol}://${location.host}/api/ws/chat?token=${userStore.token}&activityId=${props.activityId}`
  )
  socket.onopen = () => {
    connected.value = true
  }
  socket.onmessage = (event) => {
    try {
      append(JSON.parse(event.data) as ChatMessageVO)
    } catch {
      // 忽略非 JSON 心跳帧
    }
  }
  socket.onclose = () => {
    connected.value = false
    if (!closed) {
      retryTimer = window.setTimeout(connect, 5000)
    }
  }
}

/** 发送消息：内容去空白后提交，成功后清空输入并追加到列表 */
async function onSend() {
  const content = input.value.trim()
  if (!content || sending.value) {
    return
  }
  sending.value = true
  try {
    const message = await sendChatMessage(props.activityId, content)
    input.value = ''
    append(message)
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    sending.value = false
  }
}

/** Enter 发送，Shift + Enter 换行 */
function onKeydown(event: Event) {
  const keyboard = event as KeyboardEvent
  if (keyboard.key === 'Enter' && !keyboard.shiftKey) {
    keyboard.preventDefault()
    onSend()
  }
}

/** 判断消息是否由当前用户发送，用于气泡左右对齐 */
function isMine(message: ChatMessageVO) {
  return String(message.senderId) === String(userStore.userInfo?.id)
}

/** 时间简化显示：只保留月-日与时分 */
function formatTime(time: string) {
  return time ? time.replace('T', ' ').slice(5, 16) : ''
}

// 挂载后加载历史消息并建立实时连接
onMounted(() => {
  loadHistory()
  connect()
})

// 卸载时标记关闭并释放连接，防止内存泄漏
onUnmounted(() => {
  closed = true
  window.clearTimeout(retryTimer)
  socket?.close()
})
</script>

<template>
  <div class="chat">
    <!-- 连接状态与可见范围提示 -->
    <div class="chat__status">
      <el-tag :type="connected ? 'success' : 'info'" size="small">
        {{ connected ? '实时连接中' : '连接中…' }}
      </el-tag>
      <span class="chat__hint">仅活动参与成员可见</span>
    </div>

    <!-- 消息列表：本人消息靠右显示 -->
    <div ref="listRef" class="chat__list">
      <div
        v-for="message in messages"
        :key="message.id"
        class="chat__item"
        :class="{ 'chat__item--mine': isMine(message) }"
      >
        <div class="chat__meta">
          <span>{{ message.senderName }}</span>
          <span>{{ formatTime(message.createTime) }}</span>
        </div>
        <div class="chat__bubble">{{ message.content }}</div>
      </div>
      <el-empty v-if="!messages.length" description="还没有讨论，说点什么吧" :image-size="60" />
    </div>

    <!-- 输入区：Enter 发送，Shift + Enter 换行 -->
    <div class="chat__editor">
      <el-input
        v-model="input"
        type="textarea"
        :rows="2"
        maxlength="500"
        show-word-limit
        placeholder="输入消息，Enter 发送，Shift + Enter 换行"
        @keydown="onKeydown"
      />
      <el-button type="primary" :loading="sending" :disabled="!input.trim()" @click="onSend">
        发送
      </el-button>
    </div>
  </div>
</template>

<style scoped lang="scss">
/* 聊天区整体纵向布局 */
.chat {
  display: flex;
  flex-direction: column;
  height: 100%;
  gap: 10px;

  &__status {
    display: flex;
    align-items: center;
    gap: 8px;
  }

  &__hint {
    font-size: 12px;
    color: var(--el-text-color-secondary);
  }

  &__list {
    flex: 1;
    min-height: 0;
    overflow-y: auto;
    padding: 12px;
    background: var(--el-fill-color-lighter);
    border-radius: 8px;
  }

  /* 消息气泡：本人气泡使用主题色并靠右 */
  &__item {
    display: flex;
    flex-direction: column;
    margin-bottom: 12px;

    &--mine {
      align-items: flex-end;

      .chat__bubble {
        background: var(--el-color-primary);
        color: #fff;
      }
    }
  }

  &__meta {
    display: flex;
    gap: 8px;
    font-size: 12px;
    color: var(--el-text-color-secondary);
    margin-bottom: 4px;
  }

  &__bubble {
    max-width: 80%;
    padding: 8px 12px;
    border-radius: 8px;
    background: #fff;
    color: var(--el-text-color-primary);
    line-height: 1.6;
    white-space: pre-wrap;
    word-break: break-word;
    border: 1px solid var(--el-border-color-lighter);
  }

  /* 输入区：文本域与发送按钮底部对齐 */
  &__editor {
    display: flex;
    gap: 8px;
    align-items: flex-end;
  }
}
</style>
