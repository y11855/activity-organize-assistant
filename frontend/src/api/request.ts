// Axios 实例封装：统一 baseURL、token 注入、响应解包与错误提示
import axios, {
  type AxiosInstance,
  type AxiosRequestConfig,
  type InternalAxiosRequestConfig
} from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores'


const service: AxiosInstance = axios.create({

  baseURL: '/api',

  timeout: 60000,

  headers: { 'Content-Type': 'application/json' }
})

// 附带前端去重键的请求配置，__dedupeKey 只在前端流转，不会发送到后端
type DedupeConfig = InternalAxiosRequestConfig & { __dedupeKey?: string }


const pendingRequests = new Set<string>()

const MUTATING_METHODS = ['post', 'put', 'delete']


function buildDedupeKey(config: InternalAxiosRequestConfig): string | null {
  const method = (config.method ?? 'get').toLowerCase()
  //  只拦写请求：GET 幂等，重复发只是浪费带宽；POST/PUT/DELETE 重复会真的写两条数据
  if (!MUTATING_METHODS.includes(method)) {
    return null
  }

  if (typeof FormData !== 'undefined' && config.data instanceof FormData) {
    return null
  }
  //  key 带参数和请求体：同一接口不同参数是不同业务（如给不同用户分配角色），不能互拦
  return `${method}|${config.url}|${JSON.stringify(config.params ?? '')}|${JSON.stringify(config.data ?? '')}`
}

//请求结束后释放去重键，让同一操作可以再次提交。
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
      //  key 已存在 = 上一次同样的请求还没回来，直接在前端拦掉，不打到后端
      if (pendingRequests.has(dedupeKey)) {
        ElMessage.warning('请求处理中，请勿重复提交')

        return Promise.reject(new axios.Cancel('duplicate request'))
      }
      pendingRequests.add(dedupeKey)

        ; (config as DedupeConfig).__dedupeKey = dedupeKey
    }
    const userStore = useUserStore()

    if (userStore.token) {
      config.headers.Authorization = `Bearer ${userStore.token}`
    }
    return config
  },
  (error) => Promise.reject(error)
)

// 登录过期：清空本地凭据并回到登录页

function handleUnauthorized() {
  const userStore = useUserStore()
  userStore.logout()
  if (window.location.pathname !== '/login') {
    window.location.href = '/login'
  }
}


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

// 响应拦截器。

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

    // 401：token 失效。
    if (status === 401) {
      handleUnauthorized()
      return Promise.reject(error)
    }

    // 429：限流。提示等待秒数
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


export function request<T = unknown>(config: AxiosRequestConfig): Promise<T> {
  return service.request<unknown, T>(config) as Promise<T>
}

export default service