// 工具函数：日期格式化、防抖、Blob 下载等通用方法
import dayjs from 'dayjs'
import type { MessageVO } from '@/types'

/** 活动属性标签（与后端 ActivityTag 枚举保持一致） */
export const ACTIVITY_TAGS = [
  { value: 'sports', label: '运动' },
  { value: 'art', label: '艺术' },
  { value: 'academic', label: '学术' },
  { value: 'public_welfare', label: '公益' },
  { value: 'social', label: '社交' },
  { value: 'entertainment', label: '娱乐' },
  { value: 'other', label: '其他' }
]

/** 活动标签编码转中文名，未匹配返回空串 */
export function activityTagLabel(tag?: string) {
  return ACTIVITY_TAGS.find((item) => item.value === tag)?.label ?? ''
}

/** 时间格式化：入参可为 Date 或可被 dayjs 解析的字符串，默认输出到秒 */
export function formatDate(date: string | Date, format = 'YYYY-MM-DD HH:mm:ss') {
  return dayjs(date).format(format)
}

/** 下载 Blob 文件 */
export function downloadBlob(blob: Blob, filename: string) {
  const url = window.URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  link.click()
  // 立即 revoke 可能让浏览器还没来得及读取 blob 就开始下载就被取消，延迟释放更稳妥
  setTimeout(() => window.URL.revokeObjectURL(url), 1000)
}

/**
 * 站内消息点击后的跳转地址：按消息类型落到对应业务模块。
 * 返回空串表示该消息没有对应模块（如系统通知），前端只标记已读、不跳转。
 */
export function messageTarget(msg: Pick<MessageVO, 'msgType' | 'activityId' | 'content'>): string {
  // 活动类消息都带活动 ID，用于拼接详情页地址
  const id = msg.activityId ? String(msg.activityId) : ''
  switch (msg.msgType) {
    case 'activity_joined':
      // 已参与通知 → 活动详情
      return id ? `/activities/${id}` : ''
    case 'discussion':
      // chat=1：活动详情页挂载后自动展开「讨论」抽屉
      return id ? `/activities/${id}?chat=1` : ''
    case 'file_upload':
      // 资料更新 → 该活动的资料页
      return id ? `/activities/${id}/files` : ''
    case 'task_assigned':
      // 任务通知 → 任务分工（我的任务）
      return '/tasks'
    case 'reminder':
      // 定时提醒 → 提醒模块
      return '/reminders'
    case 'activity_feedback':
      // 活动反馈 → 从正文中解析问卷 ID，直接进入填写页；解析不到再回退问卷列表
      return feedbackFillPath(msg.content)
    default:
      return ''
  }
}

/** 从活动反馈消息正文里取出问卷 ID，拼出填写页地址；没有链接时回退到问卷列表 */
function feedbackFillPath(content?: string): string {
  const matched = content?.match(/\/questionnaires\/(\d+)/)
  return matched ? `/questionnaires/${matched[1]}/fill` : '/questionnaires'
}

type DebouncedFn<T extends (...args: any[]) => any> = ((...args: Parameters<T>) => void) & {
  // 取消防抖，清掉尚未触发的定时器
  cancel: () => void
}

/**
 * 事件防抖：wait 毫秒内的重复触发只执行最后一次，返回值带 cancel() 用于组件卸载时清理。
 *
 * 【答辩·防抖】原理：用闭包保存一个定时器句柄，每次触发都"清掉旧的 + 重设定时器"，
 * 只有最后一次触发后静默 wait 毫秒才真正执行 —— 用户手抖连点 5 次，接口只打 1 次。
 *
 * 【答辩·防抖】和节流的区别：防抖只执行最后一次（适合"提交一次"的意图）；
 * 节流是固定间隔执行一次（适合滚动、拖拽这类高频连续事件）。本项目按钮提交场景一律用防抖。
 *
 * 【答辩·防抖】泛型 T 是为了保留原函数的参数类型，调用处不会退化成 any。
 */
export function debounce<T extends (...args: any[]) => any>(fn: T, wait = 300): DebouncedFn<T> {
  // 闭包变量：每个 debounce() 调用都有自己独立的 timer，互不干扰
  let timer: ReturnType<typeof setTimeout> | null = null

  const debounced = ((...args: Parameters<T>) => {
    // 【答辩·防抖】核心一行：先清掉上一个定时器，等于把倒计时重置
    if (timer) clearTimeout(timer)
    timer = setTimeout(() => {
      fn(...args)
      timer = null
    }, wait)
  }) as DebouncedFn<T>

  // 【答辩·防抖】cancel 用于组件卸载时主动清理：setTimeout 里的回调可能在组件销毁后才触发，
  // 那时再改响应式数据会告警/报错。函数在 JS 里也是对象，所以能挂属性（交叉类型 & 实现）。
  debounced.cancel = () => {
    if (timer) {
      clearTimeout(timer)
      timer = null
    }
  }

  return debounced
}
