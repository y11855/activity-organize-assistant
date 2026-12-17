// Axios 实例封装：统一 baseURL、token 注入、响应解包与错误提示
import axios, {
  type AxiosInstance,
  type AxiosRequestConfig,
  type InternalAxiosRequestConfig
} from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores'

// axios 实例：全站接口共用，拦截器统一处理鉴权、解包与错误提示
const service: AxiosInstance = axios.create({
  // 统一前缀，开发与生产均由网关转发到后端，业务代码不再出现完整域名
  baseURL: '/api',
  // 60 秒超时：AI 生成、分片合并、导出等接口耗时较长，留足余量
  timeout: 60000,
  // 默认按 JSON 提交；文件上传接口会单独覆盖为 multipart/form-data
  headers: { 'Content-Type': 'application/json' }
})

// 附带前端去重键的请求配置，__dedupeKey 只在前端流转，不会发送到后端
type DedupeConfig = InternalAxiosRequestConfig & { __dedupeKey?: string }

/**
 * 前端防抖：相同「方法 + 地址 + 请求体」的写请求在响应返回前只放行一次，
 * 用户连续点击同一按钮时，后续请求在前端直接被拦截，不再打到后端。
 * pendingRequests 记录进行中的去重键，请求结束（成功/失败/取消）后移除。
 */
// 【答辩·防抖】第 2 层：请求去重。Set 做 O(1) 查找，存"正在飞行中"的请求 key。
// 【答辩·防抖】和第 1 层事件防抖的区别：防抖绑在某个按钮的事件上，去重绑在 HTTP 层 ——
// 两个不同按钮调同一个接口时，防抖各管各的拦不住，去重才能拦住。
const pendingRequests = new Set<string>()
// 参与去重的方法：查询类请求天然幂等，不做拦截
const MUTATING_METHODS = ['post', 'put', 'delete']

/**
 * 生成去重键：由「方法 + 地址 + 查询参数 + 请求体」组成。
 * 返回 null 表示该请求不参与去重（只读请求或 FormData 上传）。
 */
function buildDedupeKey(config: InternalAxiosRequestConfig): string | null {
  const method = (config.method ?? 'get').toLowerCase()
  // 【答辩·防抖】只拦写请求：GET 幂等，重复发只是浪费带宽；POST/PUT/DELETE 重复会真的写两条数据
  if (!MUTATING_METHODS.includes(method)) {
    return null
  }
  // 文件/分片上传使用 FormData 且常并发，不做去重
  // 【答辩·防抖】必须排除：分片上传是"同 URL、不同分片"的并发请求，按 URL 去重会把第 2 片之后全误杀
  if (typeof FormData !== 'undefined' && config.data instanceof FormData) {
    return null
  }
  // 【答辩·防抖】key 带参数和请求体：同一接口不同参数是不同业务（如给不同用户分配角色），不能互拦
  return `${method}|${config.url}|${JSON.stringify(config.params ?? '')}|${JSON.stringify(config.data ?? '')}`
}

/**
 * 请求结束后释放去重键，让同一操作可以再次提交。
 *
 * 【答辩·防抖】释放去重 key —— 最容易被写错的地方。
 * 成功和失败都必须调用：只释放成功的话，请求一旦失败 key 会永久留在 Set 里，
 * 用户之后再也提交不了同一个请求（要刷新页面才能恢复）。
 */
function releaseDedupeKey(config?: InternalAxiosRequestConfig) {
  const key = (config as DedupeConfig | undefined)?.__dedupeKey
  if (key) {
    pendingRequests.delete(key)
  }
}

// 请求拦截器：先做写请求去重，再注入 Bearer token
service.interceptors.request.use(
  (config) => {
    const dedupeKey = buildDedupeKey(config)
    if (dedupeKey) {
      // 【答辩·防抖】key 已存在 = 上一次同样的请求还没回来，直接在前端拦掉，不打到后端
      if (pendingRequests.has(dedupeKey)) {
        ElMessage.warning('请求处理中，请勿重复提交')
        // 【答辩·防抖】用 axios.Cancel 而不是普通 Error：响应拦截器里能识别出来，
        // 走"静默"分支，不会弹二次错误提示
        return Promise.reject(new axios.Cancel('duplicate request'))
      }
      pendingRequests.add(dedupeKey)
      // 【答辩·防抖】key 挂在 config 上：响应回来时只能拿到 config，靠它找回要删的 key
      ;(config as DedupeConfig).__dedupeKey = dedupeKey
    }
    const userStore = useUserStore()
    // 【答辩·鉴权】每次请求自动注入 Bearer token，业务代码里不用手写 header
    if (userStore.token) {
      config.headers.Authorization = `Bearer ${userStore.token}`
    }
    return config
  },
  (error) => Promise.reject(error)
)

// 登录过期：清空本地凭据并回到登录页
// 【答辩·鉴权】401 只做跳转、不弹提示：一次失败可能并发 3 个请求，弹 3 个错误框很难看。
// 【答辩·鉴权】用 window.location.href 而不是 router.push：token 失效时应用内存状态已经脏了，
// 硬跳转能整体重置（代价是一次整页刷新，但这里可靠性优先）。
function handleUnauthorized() {
  const userStore = useUserStore()
  userStore.logout()
  if (window.location.pathname !== '/login') {
    window.location.href = '/login'
  }
}

/**
 * 状态码兜底文案：仅在后端未返回 message 时使用。
 * 后端返回的 message 更具体（例如「你不是该活动的负责人，无权管理」），优先展示它。
 */
function errorMessage(status?: number): string {
  switch (status) {
    case 400:
      return '请求参数错误'
    case 401:
      return '未登录或登录已过期'
    case 403:
      return '无权限访问该资源'
    case 404:
      return '请求的资源不存在'
    case 405:
      return '请求方法不支持'
    case 409:
      return '当前状态不允许该操作'
    case 429:
      return '操作过于频繁，请稍后再试'
    case 500:
      return '服务器异常，请稍后重试'
    case 503:
      return '服务暂时不可用，请稍后重试'
    default:
      return '网络异常，请稍后重试'
  }
}

/**
 * 响应拦截器。
 *
 * 后端采用「HTTP 状态码 + 业务码 code」双轨：状态码表达结果类别，code 表达业务细分。
 * 因此成功走 success 分支、失败走 error 分支，两处都需要处理。
 */
service.interceptors.response.use(
  (response) => {
    releaseDedupeKey(response.config)
    // 文件下载等二进制响应直接返回
    if (response.config.responseType === 'blob') {
      return response.data
    }
    // 204 No Content（删除、置状态等无返回体的成功响应）
    if (response.status === 204 || response.data === '') {
      return undefined
    }
    const { code, message, data } = response.data ?? {}
    // 非统一结构（例如第三方回调）直接透传
    if (code === undefined) {
      return response.data
    }
    if (code === 200) {
      return data ?? response.data
    }
    // 兜底：HTTP 2xx 但业务码非成功（正常不应出现，防御性处理）
    ElMessage.error(message || '请求失败')
    return Promise.reject(new Error(message || 'Error'))
  },
  (error) => {
    releaseDedupeKey(error.config)
    // 被前端去重逻辑拦截的请求无需提示
    if (axios.isCancel(error)) {
      return Promise.reject(error)
    }
    const status: number | undefined = error.response?.status
    const payload = error.response?.data
    const body = (payload && typeof payload === 'object' ? payload : {}) as {
      code?: number
      message?: string
    }
    const message: string = body.message || errorMessage(status)

    // 401：token 失效。只做跳转，不弹提示，避免页面上叠出多个错误框
    if (status === 401) {
      handleUnauthorized()
      return Promise.reject(error)
    }

    // 429：限流。后端带 Retry-After 头，提示用户等待秒数
    if (status === 429) {
      const retryAfter = error.response?.headers?.['retry-after']
      ElMessage.warning(
        retryAfter ? `${message}（约 ${retryAfter} 秒后可重试）` : message
      )
      return Promise.reject(error)
    }

    ElMessage.error(message)
    return Promise.reject(error)
  }
)

/**
 * 统一请求入口：泛型 T 为解包后的业务数据类型（拦截器已剥掉外层 code/message）。
 * 业务层只需声明期望的数据类型，无需再处理 AxiosResponse。
 */
export function request<T = unknown>(config: AxiosRequestConfig): Promise<T> {
  return service.request<unknown, T>(config) as Promise<T>
}

export default service
