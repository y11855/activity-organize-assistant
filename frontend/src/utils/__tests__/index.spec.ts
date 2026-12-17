// 单元测试：通用工具函数（标签映射、时间格式化、消息跳转、防抖、Blob 下载）
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { activityTagLabel, formatDate, messageTarget, debounce, downloadBlob } from '../index'

describe('activityTagLabel', () => {
  it('命中编码时返回中文标签', () => {
    expect(activityTagLabel('sports')).toBe('运动')
    expect(activityTagLabel('public_welfare')).toBe('公益')
  })

  it('编码不存在或为空时返回空串', () => {
    expect(activityTagLabel('unknown')).toBe('')
    expect(activityTagLabel()).toBe('')
  })
})

describe('formatDate', () => {
  it('默认输出到秒', () => {
    expect(formatDate('2026-12-12 10:30:00')).toBe('2026-12-12 10:30:00')
  })

  it('支持自定义格式', () => {
    expect(formatDate('2026-12-12 10:30:00', 'YYYY/MM/DD')).toBe('2026/12/12')
  })
})

describe('messageTarget', () => {
  it('活动类消息跳到对应活动页面', () => {
    expect(messageTarget({ msgType: 'activity_joined', activityId: '100' })).toBe('/activities/100')
    expect(messageTarget({ msgType: 'discussion', activityId: '100' })).toBe('/activities/100?chat=1')
    expect(messageTarget({ msgType: 'file_upload', activityId: '100' })).toBe('/activities/100/files')
  })

  it('模块类消息跳到固定路径', () => {
    expect(messageTarget({ msgType: 'task_assigned' })).toBe('/tasks')
    expect(messageTarget({ msgType: 'reminder' })).toBe('/reminders')
  })

  it('活动反馈消息从正文解析问卷 ID 直达填写页', () => {
    expect(
      messageTarget({
        msgType: 'activity_feedback',
        content: '诚邀您填写反馈问卷：/questionnaires/2131703105153273858/fill'
      })
    ).toBe('/questionnaires/2131703105153273858/fill')
    // 正文没有问卷链接时回退到问卷列表
    expect(messageTarget({ msgType: 'activity_feedback' })).toBe('/questionnaires')
  })

  it('系统通知不跳转', () => {
    expect(messageTarget({ msgType: 'system' })).toBe('')
  })

  it('活动类消息缺少活动 ID 时不跳转', () => {
    expect(messageTarget({ msgType: 'activity_joined' })).toBe('')
    expect(messageTarget({ msgType: 'discussion' })).toBe('')
  })
})

describe('debounce', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('间隔内的多次调用只执行最后一次', () => {
    const fn = vi.fn()
    const debounced = debounce(fn, 300)

    debounced('a')
    debounced('b')
    vi.advanceTimersByTime(299)
    expect(fn).not.toHaveBeenCalled()

    vi.advanceTimersByTime(1)
    expect(fn).toHaveBeenCalledTimes(1)
    expect(fn).toHaveBeenCalledWith('b')
  })

  it('cancel 后不再执行', () => {
    const fn = vi.fn()
    const debounced = debounce(fn, 300)

    debounced()
    debounced.cancel()
    vi.advanceTimersByTime(1000)

    expect(fn).not.toHaveBeenCalled()
  })
})

describe('downloadBlob', () => {
  it('创建临时地址并触发下载链接点击', () => {
    const createObjectURL = vi.fn(() => 'blob:mock-url')
    const revokeObjectURL = vi.fn()
    Object.assign(window.URL, { createObjectURL, revokeObjectURL })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    downloadBlob(new Blob(['x']), 'demo.txt')

    expect(createObjectURL).toHaveBeenCalledTimes(1)
    expect(click).toHaveBeenCalledTimes(1)
  })
})
