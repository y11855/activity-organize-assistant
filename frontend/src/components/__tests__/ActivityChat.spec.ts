// 组件测试：活动群聊（历史消息、WebSocket 收发/重连、文本与媒体消息、录音、卸载清理）
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi, type MockInstance } from 'vitest'
import ActivityChat from '../ActivityChat.vue'
import {
  createChatWsTicket,
  listChatMessages,
  sendChatMessage,
  uploadChatMedia
} from '@/api/chat'
import type { ChatMessageVO } from '@/types'

vi.mock('@/stores', () => ({
  useUserStore: () => ({ userInfo: { id: '1' } })
}))
vi.mock('@/api/chat', () => ({
  listChatMessages: vi.fn(),
  sendChatMessage: vi.fn(),
  uploadChatMedia: vi.fn(),
  createChatWsTicket: vi.fn()
}))

const mockList = vi.mocked(listChatMessages)
const mockSend = vi.mocked(sendChatMessage)
const mockUpload = vi.mocked(uploadChatMedia)
const mockTicket = vi.mocked(createChatWsTicket)

function makeMessage(overrides: Partial<ChatMessageVO> = {}): ChatMessageVO {
  return {
    id: 'msg-1',
    activityId: '100',
    senderId: '2',
    senderName: '张三',
    type: 'text',
    content: '消息内容',
    createTime: '2026-12-17T10:20:30',
    ...overrides
  }
}

/** 可控的 WebSocket 替身：记录连接并在测试中手动触发 open/message/close */
class FakeWebSocket {
  static instances: FakeWebSocket[] = []
  url: string
  closed = false
  onopen: (() => void) | null = null
  onmessage: ((event: { data: string }) => void) | null = null
  onclose: (() => void) | null = null

  constructor(url: string) {
    this.url = url
    FakeWebSocket.instances.push(this)
  }

  open() {
    this.onopen?.()
  }

  receive(data: unknown) {
    this.onmessage?.({ data: typeof data === 'string' ? data : JSON.stringify(data) })
  }

  disconnect() {
    this.onclose?.()
  }

  close() {
    this.closed = true
  }
}

/** 录音器替身：stop 时先产出数据再触发 onstop，与浏览器行为一致 */
class FakeMediaRecorder {
  static isTypeSupported = vi.fn(() => true)
  state: 'inactive' | 'recording' = 'inactive'
  mimeType = 'audio/webm'
  ondataavailable: ((event: { data: Blob }) => void) | null = null
  onstop: (() => void) | null = null

  start = vi.fn(() => {
    this.state = 'recording'
  })

  stop = vi.fn(() => {
    this.state = 'inactive'
    this.ondataavailable?.({ data: new Blob(['voice'], { type: this.mimeType }) })
    this.onstop?.()
  })
}

const mounted: VueWrapper[] = []
let warningSpy: MockInstance<typeof ElMessage.warning>
let errorSpy: MockInstance<typeof ElMessage.error>

function mountChatRaw(history: ChatMessageVO[] = []) {
  mockList.mockResolvedValue(history)
  const wrapper = mount(ActivityChat, {
    props: { activityId: '100' },
    global: { plugins: [ElementPlus] }
  })
  mounted.push(wrapper)
  return wrapper
}

async function mountChat(history: ChatMessageVO[] = []) {
  const wrapper = mountChatRaw(history)
  await flushPromises()
  return wrapper
}

function sendButton(wrapper: VueWrapper) {
  return wrapper.findAll('button').find((button) => button.text().includes('发送'))!
}

function micButton(wrapper: VueWrapper) {
  return wrapper.findAll('.chat__tools button')[1]
}

async function selectFile(wrapper: VueWrapper, file: File) {
  const input = wrapper.find('input[type="file"]')
  Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
  await input.trigger('change')
  await flushPromises()
}

beforeEach(() => {
  FakeWebSocket.instances = []
  mockList.mockReset()
  mockSend.mockReset()
  mockUpload.mockReset()
  mockTicket.mockReset()
  mockTicket.mockResolvedValue('ticket/1')
  vi.stubGlobal('WebSocket', FakeWebSocket)
  warningSpy = vi.spyOn(ElMessage, 'warning').mockImplementation((() => ({ close: () => {} })) as any)
  errorSpy = vi.spyOn(ElMessage, 'error').mockImplementation((() => ({ close: () => {} })) as any)
})

afterEach(() => {
  mounted.splice(0).forEach((wrapper) => wrapper.unmount())
  Reflect.deleteProperty(navigator, 'mediaDevices')
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('ActivityChat', () => {
  it('挂载后加载历史消息，并用一次性票据建立 WebSocket 连接', async () => {
    const history = [
      makeMessage({ id: 'h1', senderId: '1', senderName: '我', content: '大家好' }),
      makeMessage({ id: 'h2', type: 'image', content: '图片说明', mediaUrl: '/img.png' }),
      makeMessage({ id: 'h3', type: 'voice', mediaUrl: '/voice.webm' })
    ]
    const wrapper = await mountChat(history)

    expect(mockList).toHaveBeenCalledWith('100')
    expect(mockTicket).toHaveBeenCalledWith('100')
    expect(FakeWebSocket.instances).toHaveLength(1)

    const socket = FakeWebSocket.instances[0]
    const protocol = location.protocol === 'https:' ? 'wss' : 'ws'
    expect(socket.url).toBe(
      `${protocol}://${location.host}/api/ws/chat?ticket=${encodeURIComponent('ticket/1')}`
    )
    expect(wrapper.text()).toContain('连接中')
    expect(wrapper.findAll('.chat__item')).toHaveLength(3)
    expect(wrapper.findAll('.chat__item--mine')).toHaveLength(1)
    expect(wrapper.find('.chat__image').exists()).toBe(true)
    expect(wrapper.find('.chat__audio').exists()).toBe(true)
    expect(wrapper.text()).toContain('12-17 10:20')

    socket.open()
    await nextTick()
    expect(wrapper.text()).toContain('实时连接中')
  })

  it('发送文本消息后清空输入，并按消息 ID 合并 WebSocket 广播', async () => {
    const sent = makeMessage({ id: 'sent-1', senderId: '1', senderName: '我', content: '你好' })
    mockSend.mockResolvedValue(sent)
    const wrapper = await mountChat()

    const textarea = wrapper.find('textarea')
    await textarea.setValue(' 你好 ')
    await sendButton(wrapper).trigger('click')
    await flushPromises()

    expect(mockSend).toHaveBeenCalledWith('100', { type: 'text', content: '你好' })
    expect((textarea.element as HTMLTextAreaElement).value).toBe('')
    expect(wrapper.findAll('.chat__item')).toHaveLength(1)

    const socket = FakeWebSocket.instances[0]
    // 本人发送的消息会同时从接口返回和 WebSocket 广播，按 ID 去重
    socket.receive(sent)
    await nextTick()
    expect(wrapper.findAll('.chat__item')).toHaveLength(1)

    // 非 JSON 心跳帧直接忽略，不影响已有消息
    socket.receive('not-json')
    await nextTick()
    expect(wrapper.findAll('.chat__item')).toHaveLength(1)

    socket.receive(makeMessage({ id: 'sent-2', senderId: '2', content: '收到' }))
    await nextTick()
    expect(wrapper.findAll('.chat__item')).toHaveLength(2)
    expect(wrapper.text()).toContain('收到')
  })

  it('Enter 发送消息，Shift+Enter 不触发发送', async () => {
    mockSend.mockResolvedValue(
      makeMessage({ id: 'sent-enter', senderId: '1', content: '回车发送' })
    )
    const wrapper = await mountChat()
    const textarea = wrapper.find('textarea')
    await textarea.setValue('回车发送')

    await textarea.trigger('keydown', { key: 'Enter', shiftKey: true })
    await flushPromises()
    expect(mockSend).not.toHaveBeenCalled()

    await textarea.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    expect(mockSend).toHaveBeenCalledTimes(1)
    expect(mockSend).toHaveBeenCalledWith('100', { type: 'text', content: '回车发送' })
  })

  it('发送中再次点击不会重复提交', async () => {
    let resolveSend!: (message: ChatMessageVO) => void
    mockSend.mockImplementation(
      () =>
        new Promise<ChatMessageVO>((resolve) => {
          resolveSend = resolve
        })
    )
    const wrapper = await mountChat()
    await wrapper.find('textarea').setValue('只发一次')

    await sendButton(wrapper).trigger('click')
    await sendButton(wrapper).trigger('click')

    expect(mockSend).toHaveBeenCalledTimes(1)
    resolveSend(makeMessage({ id: 'sent-once', senderId: '1', content: '只发一次' }))
    await flushPromises()
    expect(wrapper.findAll('.chat__item')).toHaveLength(1)
  })

  it('选择非图片或超过 2MB 的图片时提示并阻止上传', async () => {
    const wrapper = await mountChat()

    await selectFile(wrapper, new File(['x'], 'note.txt', { type: 'text/plain' }))
    expect(warningSpy).toHaveBeenCalledWith('请选择图片文件')
    expect(mockUpload).not.toHaveBeenCalled()

    warningSpy.mockClear()
    const oversized = new File([new Uint8Array(2 * 1024 * 1024 + 1)], 'big.gif', {
      type: 'image/gif'
    })
    await selectFile(wrapper, oversized)
    expect(warningSpy).toHaveBeenCalledWith('图片超过 2MB，请选择更小的图片')
    expect(mockUpload).not.toHaveBeenCalled()
  })

  it('选择 GIF 时跳过压缩，直接上传并发送图片消息', async () => {
    mockUpload.mockResolvedValue({ url: '/api/media/photo.gif' } as never)
    mockSend.mockResolvedValue(
      makeMessage({
        id: 'img-1',
        senderId: '1',
        senderName: '我',
        type: 'image',
        content: '',
        mediaUrl: '/api/media/photo.gif'
      })
    )
    const wrapper = await mountChat()
    const file = new File(['gif'], 'photo.gif', { type: 'image/gif' })

    await selectFile(wrapper, file)

    expect(mockUpload).toHaveBeenCalledWith('100', 'image', file, 'photo.gif')
    expect(mockSend).toHaveBeenCalledWith('100', {
      type: 'image',
      mediaUrl: '/api/media/photo.gif',
      duration: undefined
    })
    expect(wrapper.findAll('.chat__item')).toHaveLength(1)
  })

  it('选择普通图片时等比压缩为 JPEG 后上传', async () => {
    const bitmap = { width: 2560, height: 1280, close: vi.fn() }
    const createImageBitmapMock = vi.fn().mockResolvedValue(bitmap)
    vi.stubGlobal('createImageBitmap', createImageBitmapMock)
    const drawImage = vi.fn()
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue({
      drawImage
    } as unknown as CanvasRenderingContext2D)
    const compressed = new Blob(['jpeg'], { type: 'image/jpeg' })
    vi.spyOn(HTMLCanvasElement.prototype, 'toBlob').mockImplementation((callback) => {
      callback(compressed)
    })
    mockUpload.mockResolvedValue({ url: '/api/media/chat.jpg' } as never)
    mockSend.mockResolvedValue(
      makeMessage({
        id: 'img-2',
        senderId: '1',
        senderName: '我',
        type: 'image',
        content: '',
        mediaUrl: '/api/media/chat.jpg'
      })
    )
    const wrapper = await mountChat()
    const file = new File(['png'], 'photo.png', { type: 'image/png' })

    await selectFile(wrapper, file)

    expect(createImageBitmapMock).toHaveBeenCalledWith(file)
    // 2560x1280 等比缩放到最长边 1280
    expect(drawImage).toHaveBeenCalledWith(bitmap, 0, 0, 1280, 640)
    expect(bitmap.close).toHaveBeenCalled()
    expect(mockUpload).toHaveBeenCalledWith('100', 'image', compressed, '聊天图片.jpg')
    expect(mockSend).toHaveBeenCalledWith('100', {
      type: 'image',
      mediaUrl: '/api/media/chat.jpg',
      duration: undefined
    })
  })

  it('图片压缩失败时退回原图上传', async () => {
    vi.stubGlobal('createImageBitmap', vi.fn().mockRejectedValue(new Error('decode failed')))
    mockUpload.mockResolvedValue({ url: '/api/media/photo.png' } as never)
    mockSend.mockResolvedValue(
      makeMessage({
        id: 'img-3',
        senderId: '1',
        senderName: '我',
        type: 'image',
        content: '',
        mediaUrl: '/api/media/photo.png'
      })
    )
    const wrapper = await mountChat()
    const file = new File(['png'], 'photo.png', { type: 'image/png' })

    await selectFile(wrapper, file)

    expect(createImageBitmap).toHaveBeenCalledWith(file)
    expect(mockUpload).toHaveBeenCalledWith('100', 'image', file, 'photo.png')
  })

  it('浏览器不支持录音时给出提示', async () => {
    vi.stubGlobal('MediaRecorder', undefined)
    const wrapper = await mountChat()

    await micButton(wrapper).trigger('click')
    await flushPromises()

    expect(warningSpy).toHaveBeenCalledWith('当前浏览器不支持录音')
  })

  it('麦克风权限被拒绝时提示错误', async () => {
    const getUserMedia = vi.fn().mockRejectedValue(new Error('denied'))
    Object.defineProperty(navigator, 'mediaDevices', {
      value: { getUserMedia },
      configurable: true
    })
    vi.stubGlobal('MediaRecorder', FakeMediaRecorder)
    const wrapper = await mountChat()

    await micButton(wrapper).trigger('click')
    await flushPromises()

    expect(getUserMedia).toHaveBeenCalledWith({ audio: true })
    expect(errorSpy).toHaveBeenCalledWith('无法访问麦克风，请检查浏览器权限')
    expect(wrapper.text()).not.toContain('录音中')
  })

  it('点击录音按钮开始录音，再次点击结束并上传语音消息', async () => {
    const stopTrack = vi.fn()
    const getUserMedia = vi.fn().mockResolvedValue({ getTracks: () => [{ stop: stopTrack }] })
    Object.defineProperty(navigator, 'mediaDevices', {
      value: { getUserMedia },
      configurable: true
    })
    vi.stubGlobal('MediaRecorder', FakeMediaRecorder)
    mockUpload.mockResolvedValue({ url: '/api/media/voice.webm' } as never)
    mockSend.mockResolvedValue(
      makeMessage({
        id: 'voice-1',
        senderId: '1',
        senderName: '我',
        type: 'voice',
        mediaUrl: '/api/media/voice.webm'
      })
    )
    const wrapper = await mountChat()

    await micButton(wrapper).trigger('click')
    await flushPromises()
    expect(getUserMedia).toHaveBeenCalledWith({ audio: true })
    expect(wrapper.text()).toContain('录音中 0s / 60s')

    await micButton(wrapper).trigger('click')
    await flushPromises()

    expect(mockUpload).toHaveBeenCalledWith('100', 'voice', expect.any(Blob), '聊天语音.webm')
    expect(mockSend).toHaveBeenCalledWith('100', {
      type: 'voice',
      mediaUrl: '/api/media/voice.webm',
      duration: 1
    })
    expect(stopTrack).toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('录音中')
    expect(wrapper.findAll('.chat__item')).toHaveLength(1)
  })

  it('WebSocket 断开后 5 秒自动重连', async () => {
    const wrapper = await mountChat()
    const first = FakeWebSocket.instances[0]
    vi.useFakeTimers()

    first.disconnect()
    expect(wrapper.text()).toContain('连接中')
    expect(mockTicket).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(5000)

    expect(mockTicket).toHaveBeenCalledTimes(2)
    expect(FakeWebSocket.instances).toHaveLength(2)
    expect(wrapper.text()).toContain('连接中')
  })

  it('握手票据获取失败时也按断线处理并自动重试', async () => {
    vi.useFakeTimers()
    mockTicket.mockRejectedValueOnce(new Error('login expired'))
    const wrapper = mountChatRaw()

    // 等列表与票据请求完成，重连定时器在票据失败后注册
    await vi.advanceTimersByTimeAsync(0)
    expect(mockTicket).toHaveBeenCalledTimes(1)
    expect(FakeWebSocket.instances).toHaveLength(0)

    await vi.advanceTimersByTimeAsync(5000)
    expect(mockTicket).toHaveBeenCalledTimes(2)
    expect(FakeWebSocket.instances).toHaveLength(1)
    expect(wrapper.text()).toContain('连接中')
  })
})
