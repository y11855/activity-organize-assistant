<!-- 活动群聊组件：拉取历史消息 + WebSocket 实时收发，支持文本、图片与语音消息 -->
<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Microphone, Picture } from '@element-plus/icons-vue'
import { listChatMessages, sendChatMessage, uploadChatMedia, createChatWsTicket } from '@/api/chat'
import { useUserStore } from '@/stores'
import type { ChatMessageVO } from '@/types'

// 当前活动 ID：同时用于拉取历史消息与建立 WebSocket 连接
const props = defineProps<{ activityId: string }>()

const userStore = useUserStore()
// 消息列表，历史消息与 WebSocket 实时消息合并展示
const messages = ref<ChatMessageVO[]>([])
const input = ref('')
// 文本消息发送中标记，防止重复提交
const sending = ref(false)
// 图片/语音上传并发送中的标记，上传期间禁用媒体按钮
const uploading = ref(false)
// 连接状态，用于顶部提示「实时连接中」或「连接中」
const connected = ref(false)
// 消息列表容器引用，用于发送后自动滚动到底部
const listRef = ref<HTMLDivElement>()
// 隐藏的图片选择框，由「图片」按钮触发
const imageInput = ref<HTMLInputElement>()

// WebSocket 实例与三个定时器：retryTimer 负责断线重连，heartbeatTimer 负责心跳，readyTimer 负责就绪超时
let socket: WebSocket | null = null
let retryTimer: number | undefined
let heartbeatTimer: number | undefined
let readyTimer: number | undefined
// 最近一次收到 pong 的时间戳，用来判断连接是否真的还活着
let lastPongAt = 0
// 就绪帧超时：网关返回 HTTP 200 伪装升级时收不到 ready，8 秒后主动断开重连
const READY_TIMEOUT = 8000
// 指数退避：重连间隔从 1 秒开始逐次翻倍，最多 30 秒，连接成功后重置
let retryDelay = 1000
const MAX_RETRY_DELAY = 30000
// 心跳间隔 25 秒；连续 60 秒收不到 pong 就判定连接已僵死
const HEARTBEAT_INTERVAL = 25000
const HEARTBEAT_TIMEOUT = 60000
// 是否已经成功连上过：用于区分「首次连接」与「断线重连」，避免重复拉取历史
let hasOpened = false
// closed 标记组件已卸载，避免卸载后继续重连
let closed = false

// —— 语音录制状态 ——
// 是否正在录音、已录秒数（用于界面倒计时与 60 秒自动停止）
const recording = ref(false)
const recordingSeconds = ref(0)
// MediaRecorder 实例、分片缓存、计时器、开始时间与麦克风流（停止时需释放轨道）
let recorder: MediaRecorder | null = null
let recordChunks: BlobPart[] = []
let recordTimer: number | undefined
let recordStartedAt = 0
let recordStream: MediaStream | null = null

// 图片上限 2MB（与服务端限制一致），语音单次最长 60 秒
const MAX_IMAGE_SIZE = 2 * 1024 * 1024
const MAX_RECORD_SECONDS = 60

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

/** 拉取当前活动的历史消息并定位到底部（进入页面与重连后都会调用，后端存 Redis 仅保留最近消息） */
async function loadHistory() {
  try {
    messages.value = await listChatMessages(props.activityId)
    scrollToBottom()
  } catch {
    // 错误提示由请求拦截器统一处理
  }
}

/**
 * 建立 WebSocket 连接：先取一次性握手票据，再用票据建立连接。
 *
 * 连接成功后重置退避间隔、启动心跳；如果是重连，还会重新拉取一次历史，
 * 补齐「假在线」期间漏掉的推送（append 按消息 ID 去重，不会出现重复气泡）。
 */
function connect() {
  if (closed) {
    return
  }
  createChatWsTicket(props.activityId)
    .then((ticket) => {
      if (closed) {
        return
      }
      const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
      const ws = new WebSocket(
        `${protocol}://${location.host}/api/ws/chat?ticket=${encodeURIComponent(ticket)}`
      )
      socket = ws
      ws.onopen = () => {
        // 连接刚建立还不算可用：限时等待服务端 ready 帧，识别代理返回 HTTP 200 的假连接
        window.clearTimeout(readyTimer)
        readyTimer = window.setTimeout(() => ws.close(), READY_TIMEOUT)
      }
      ws.onmessage = (event) => {
        let payload: ChatMessageVO | { type: string }
        try {
          payload = JSON.parse(event.data)
        } catch {
          return
        }
        if (payload.type === 'ready') {
          // 收到就绪帧才认为连接可用：重置退避、启动心跳并按需补拉历史
          window.clearTimeout(readyTimer)
          connected.value = true
          retryDelay = 1000
          lastPongAt = Date.now()
          startHeartbeat()
          // 首次连接的历史已由挂载时加载，只有重连才需要再补一次
          if (hasOpened) {
            loadHistory()
          }
          hasOpened = true
          return
        }
        // 心跳应答只刷新时间戳，不渲染成聊天气泡
        if (payload.type === 'pong') {
          lastPongAt = Date.now()
          return
        }
        append(payload as ChatMessageVO)
      }
      ws.onerror = () => {
        // 握手失败或被网关伪装成普通 HTTP 响应时触发，关闭后由 onclose 统一重连
        ws.close()
      }
      ws.onclose = () => {
        // 只处理当前连接的关闭，避免旧连接影响新连接的状态
        if (socket !== ws) {
          return
        }
        window.clearTimeout(readyTimer)
        connected.value = false
        stopHeartbeat()
        socket = null
        scheduleReconnect()
      }
    })
    .catch(() => {
      // 票据获取失败（如登录已过期）按断线处理，同样走退避重连
      scheduleReconnect()
    })
}

/**
 * 指数退避重连：第 1 次等 1 秒、第 2 次 2 秒、第 3 次 4 秒……最多 30 秒。
 * 服务重启或网络整体故障时，客户端不会整齐地每 5 秒重试一次，避免把刚恢复的服务打满。
 */
function scheduleReconnect() {
  if (closed) {
    return
  }
  window.clearTimeout(retryTimer)
  retryTimer = window.setTimeout(connect, retryDelay)
  retryDelay = Math.min(retryDelay * 2, MAX_RETRY_DELAY)
}

/** 启动心跳：每 25 秒发一次 ping；超过 60 秒没收到 pong 就主动断开，交给重连逻辑处理 */
function startHeartbeat() {
  stopHeartbeat()
  heartbeatTimer = window.setInterval(() => {
    if (!socket || socket.readyState !== WebSocket.OPEN) {
      return
    }
    if (Date.now() - lastPongAt > HEARTBEAT_TIMEOUT) {
      // 连接已僵死：主动 close 触发 onclose，由退避逻辑重新建立连接
      socket.close()
      return
    }
    socket.send(JSON.stringify({ type: 'ping' }))
  }, HEARTBEAT_INTERVAL)
}

/** 停止心跳定时器，连接关闭与组件卸载时都要调用 */
function stopHeartbeat() {
  window.clearInterval(heartbeatTimer)
}

/** 发送文本消息：内容去空白后提交，成功后清空输入并追加到列表 */
async function onSend() {
  const content = input.value.trim()
  if (!content || sending.value) {
    return
  }
  sending.value = true
  try {
    const message = await sendChatMessage(props.activityId, { type: 'text', content })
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

/** 打开系统图片选择框 */
function pickImage() {
  imageInput.value?.click()
}

/** 选择图片后先压缩再上传发送；超过 2MB 直接提示，避免无效上传 */
async function onImageSelected(event: Event) {
  const target = event.target as HTMLInputElement
  const file = target.files?.[0]
  // 清空选择值，保证连续选择同一张图片也能触发 change
  target.value = ''
  if (!file) {
    return
  }
  if (!file.type.startsWith('image/')) {
    ElMessage.warning('请选择图片文件')
    return
  }
  const compressed = await compressImage(file)
  if (compressed.blob.size > MAX_IMAGE_SIZE) {
    ElMessage.warning('图片超过 2MB，请选择更小的图片')
    return
  }
  await sendMedia('image', compressed.blob, compressed.fileName)
}

/**
 * 图片压缩：等比缩放到最长边 1280px 后输出 JPEG（质量 0.85）。
 * GIF 原样返回（压成 JPEG 会丢动画）；压缩失败时退回原图，由服务端大小校验兜底。
 */
async function compressImage(file: File): Promise<{ blob: Blob; fileName: string }> {
  if (file.type === 'image/gif') {
    return { blob: file, fileName: file.name }
  }
  try {
    const bitmap = await createImageBitmap(file)
    const scale = Math.min(1, 1280 / Math.max(bitmap.width, bitmap.height))
    const canvas = document.createElement('canvas')
    canvas.width = Math.max(1, Math.round(bitmap.width * scale))
    canvas.height = Math.max(1, Math.round(bitmap.height * scale))
    const context = canvas.getContext('2d')
    if (!context) {
      bitmap.close()
      return { blob: file, fileName: file.name }
    }
    context.drawImage(bitmap, 0, 0, canvas.width, canvas.height)
    bitmap.close()
    const blob = await new Promise<Blob | null>((resolve) =>
      canvas.toBlob(resolve, 'image/jpeg', 0.85)
    )
    return blob ? { blob, fileName: '聊天图片.jpg' } : { blob: file, fileName: file.name }
  } catch {
    return { blob: file, fileName: file.name }
  }
}

/**
 * 上传媒体并发送消息：先上传拿访问地址，再以 image/voice 类型发送；
 * 媒体文件只落盘不建库记录，聊天消息由服务端先写 Redis 再异步落库。
 */
async function sendMedia(
  type: 'image' | 'voice',
  blob: Blob,
  fileName: string,
  duration?: number
) {
  uploading.value = true
  try {
    const upload = await uploadChatMedia(props.activityId, type, blob, fileName)
    const message = await sendChatMessage(props.activityId, {
      type,
      mediaUrl: upload.url,
      duration
    })
    append(message)
  } catch {
    // 错误提示由请求拦截器统一处理
  } finally {
    uploading.value = false
  }
}

/** 录音按钮：未录音时开始，录音中则结束并发送 */
async function toggleRecord() {
  if (recording.value) {
    stopRecord()
    return
  }
  await startRecord()
}

/** 开始录音：申请麦克风权限，最长 60 秒后自动结束 */
async function startRecord() {
  if (uploading.value) {
    return
  }
  if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === 'undefined') {
    ElMessage.warning('当前浏览器不支持录音')
    return
  }
  try {
    recordStream = await navigator.mediaDevices.getUserMedia({ audio: true })
  } catch {
    ElMessage.error('无法访问麦克风，请检查浏览器权限')
    return
  }
  const mimeType = pickRecorderMimeType()
  recorder = new MediaRecorder(recordStream, mimeType ? { mimeType } : undefined)
  recordChunks = []
  recorder.ondataavailable = (event) => {
    if (event.data.size > 0) {
      recordChunks.push(event.data)
    }
  }
  recorder.onstop = async () => {
    const currentMime = recorder?.mimeType || 'audio/webm'
    const duration = Math.max(1, Math.round((Date.now() - recordStartedAt) / 1000))
    const blob = new Blob(recordChunks, { type: currentMime })
    cleanupRecorder()
    // 录音为空（权限被中途收回等）时不上传空文件
    if (blob.size > 0) {
      await sendMedia('voice', blob, voiceFileName(currentMime), duration)
    }
  }
  recordStartedAt = Date.now()
  recording.value = true
  recordingSeconds.value = 0
  recorder.start()
  // 每 500ms 刷新一次秒数，达到上限自动结束，避免录出超长文件
  recordTimer = window.setInterval(() => {
    recordingSeconds.value = Math.round((Date.now() - recordStartedAt) / 1000)
    if (recordingSeconds.value >= MAX_RECORD_SECONDS) {
      stopRecord()
    }
  }, 500)
}

/** 结束录音：触发 onstop 回调完成上传与发送 */
function stopRecord() {
  if (recorder && recorder.state !== 'inactive') {
    recorder.stop()
  }
}

/** 释放录音资源：停止计时、关闭麦克风轨道并重置状态 */
function cleanupRecorder() {
  window.clearInterval(recordTimer)
  recordTimer = undefined
  recording.value = false
  recordingSeconds.value = 0
  recordStream?.getTracks().forEach((track) => track.stop())
  recordStream = null
  recorder = null
  recordChunks = []
}

/** 选出浏览器支持的录音格式，优先 opus 编码的 webm */
function pickRecorderMimeType() {
  const candidates = ['audio/webm;codecs=opus', 'audio/webm', 'audio/ogg;codecs=opus', 'audio/mp4']
  return candidates.find((type) => MediaRecorder.isTypeSupported(type)) || ''
}

/** 按录音格式生成上传文件名，扩展名需在服务端语音白名单内 */
function voiceFileName(mimeType: string) {
  if (mimeType.includes('ogg')) {
    return '聊天语音.ogg'
  }
  if (mimeType.includes('mp4')) {
    return '聊天语音.m4a'
  }
  return '聊天语音.webm'
}

// 挂载后加载历史消息并建立实时连接
onMounted(() => {
  loadHistory()
  connect()
})

// 卸载时标记关闭并释放连接、定时器与录音资源，防止内存泄漏与离开后仍上传
onUnmounted(() => {
  closed = true
  window.clearTimeout(retryTimer)
  window.clearTimeout(readyTimer)
  stopHeartbeat()
  socket?.close()
  if (recorder && recorder.state !== 'inactive') {
    // 丢弃未完成的录音，不再触发上传
    recorder.onstop = null
    recorder.stop()
  }
  cleanupRecorder()
})
</script>

<template>
  <div class="chat">
    <!-- 连接状态与可见范围提示 -->
    <div class="chat__status">
      <el-tag :type="connected ? 'success' : 'info'" size="small">
        {{ connected ? '实时连接中' : '连接中…' }}
      </el-tag>
      <span class="chat__hint">仅活动参与成员可见 · 聊天记录仅保留最近消息</span>
    </div>

    <!-- 消息列表：本人消息靠右显示，按类型渲染图片、语音或文本气泡 -->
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
        <!-- 图片消息：点击可放大预览 -->
        <div
          v-if="message.type === 'image' && message.mediaUrl"
          class="chat__bubble chat__bubble--media"
        >
          <el-image
            class="chat__image"
            :src="message.mediaUrl"
            :preview-src-list="[message.mediaUrl]"
            fit="cover"
            preview-teleported
          />
          <div v-if="message.content" class="chat__caption">{{ message.content }}</div>
        </div>
        <!-- 语音消息：使用原生播放器，便于拖动进度与暂停 -->
        <div
          v-else-if="message.type === 'voice' && message.mediaUrl"
          class="chat__bubble chat__bubble--media"
        >
          <audio class="chat__audio" :src="message.mediaUrl" controls preload="metadata" />
        </div>
        <!-- 文本消息 -->
        <div v-else class="chat__bubble">{{ message.content }}</div>
      </div>
      <el-empty v-if="!messages.length" description="还没有讨论，说点什么吧" :image-size="60" />
    </div>

    <!-- 输入区：图片、语音按钮 + 文本输入；Enter 发送，Shift + Enter 换行 -->
    <div class="chat__editor">
      <div class="chat__tools">
        <el-tooltip content="发送图片（自动压缩，≤2MB）" placement="top">
          <el-button
            circle
            :icon="Picture"
            :disabled="uploading || recording"
            @click="pickImage"
          />
        </el-tooltip>
        <el-tooltip
          :content="recording ? '点击结束并发送' : '录制语音（最长 60 秒）'"
          placement="top"
        >
          <el-button
            circle
            :icon="Microphone"
            :type="recording ? 'danger' : 'default'"
            :disabled="uploading"
            @click="toggleRecord"
          />
        </el-tooltip>
        <span v-if="recording" class="chat__recording">
          录音中 {{ recordingSeconds }}s / {{ MAX_RECORD_SECONDS }}s
        </span>
        <span v-else-if="uploading" class="chat__recording">上传中…</span>
        <!-- 隐藏的图片选择框，由上方图片按钮触发 -->
        <input
          ref="imageInput"
          type="file"
          accept="image/*"
          class="chat__file-input"
          @change="onImageSelected"
        />
      </div>
      <div class="chat__input-row">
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

    /* 媒体气泡：图片与语音不需要文字内边距 */
    &--media {
      padding: 6px;
    }
  }

  /* 图片消息：限制最大尺寸，避免长图撑破气泡 */
  &__image {
    display: block;
    max-width: 220px;
    max-height: 220px;
    border-radius: 6px;
    cursor: zoom-in;
  }

  /* 图片说明文字 */
  &__caption {
    margin-top: 4px;
    font-size: 13px;
    line-height: 1.5;
  }

  /* 语音消息：原生播放器宽度固定，保证气泡不随文本变化 */
  &__audio {
    display: block;
    width: 240px;
    max-width: 100%;
    height: 36px;
  }

  /* 输入区：工具栏与文本输入分两行 */
  &__editor {
    display: flex;
    flex-direction: column;
    gap: 8px;
  }

  &__tools {
    display: flex;
    align-items: center;
    gap: 8px;
  }

  &__recording {
    font-size: 12px;
    color: var(--el-color-danger);
  }

  /* 隐藏的图片选择框 */
  &__file-input {
    display: none;
  }

  &__input-row {
    display: flex;
    gap: 8px;
    align-items: flex-end;
  }
}
</style>
