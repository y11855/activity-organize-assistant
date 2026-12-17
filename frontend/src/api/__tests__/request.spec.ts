// 单元测试：Axios 封装（token 注入、响应解包、错误提示、401/429、写请求去重）
import axios, {
  AxiosError,
  type AxiosResponse,
  type InternalAxiosRequestConfig
} from 'axios'
import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('element-plus', () => ({
  ElMessage: {
    warning: vi.fn(),
    error: vi.fn()
  }
}))
vi.mock('@/stores', () => ({
  useUserStore: vi.fn()
}))

import service, { request } from '../request'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores'

const warningMock = vi.mocked(ElMessage.warning)
const errorMock = vi.mocked(ElMessage.error)
const mockUseUserStore = vi.mocked(useUserStore)
const logoutMock = vi.fn()

function makeResponse<T>(
  config: InternalAxiosRequestConfig,
  data: T,
  overrides: Partial<AxiosResponse<T>> = {}
): AxiosResponse<T> {
  return {
    data,
    status: 200,
    statusText: 'OK',
    headers: {},
    config,
    ...overrides
  }
}

/** 返回固定数据的适配器：绕过真实网络，直接走请求/响应拦截器 */
function okAdapter<T>(data: T, overrides: Partial<AxiosResponse<T>> = {}) {
  return vi.fn(async (config: InternalAxiosRequestConfig) =>
    makeResponse(config, data, overrides)
  )
}

/** 抛出带 HTTP 响应体的错误适配器 */
function errorAdapter(
  status: number,
  body: unknown = '',
  headers: Record<string, string> = {}
) {
  return vi.fn(async (config: InternalAxiosRequestConfig) => {
    const response = makeResponse(config, body, { status, statusText: 'Error', headers })
    throw new AxiosError(
      `Request failed with status code ${status}`,
      'ERR_BAD_RESPONSE',
      config,
      null,
      response
    )
  })
}

beforeEach(() => {
  mockUseUserStore.mockReset()
  mockUseUserStore.mockReturnValue({
    token: 'token-1',
    logout: logoutMock
  } as unknown as ReturnType<typeof useUserStore>)
  warningMock.mockReset()
  errorMock.mockReset()
  logoutMock.mockReset()
  // 避免 401 分支触发 jsdom 不支持的页面跳转
  window.history.replaceState(null, '', '/login')
})

describe('请求拦截与响应解包', () => {
  it('自动注入 Bearer token 并解包 code/data 结构', async () => {
    let captured: InternalAxiosRequestConfig | undefined
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => {
      captured = config
      return makeResponse(config, { code: 200, message: 'ok', data: { id: 'u1' } })
    })

    await expect(service.get('/test-auth', { adapter })).resolves.toEqual({ id: 'u1' })
    expect(captured?.headers.Authorization).toBe('Bearer token-1')
  })

  it('未登录时不附加 Authorization 请求头', async () => {
    mockUseUserStore.mockReturnValue({
      token: '',
      logout: logoutMock
    } as unknown as ReturnType<typeof useUserStore>)
    let captured: InternalAxiosRequestConfig | undefined
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) => {
      captured = config
      return makeResponse(config, { code: 200, data: 'ok' })
    })

    await expect(service.get('/test-anonymous', { adapter })).resolves.toBe('ok')
    expect(captured?.headers.Authorization).toBeUndefined()
  })

  it('204 No Content 与空字符串响应返回 undefined', async () => {
    await expect(
      service.get('/test-204', { adapter: okAdapter(undefined, { status: 204 }) })
    ).resolves.toBeUndefined()
    await expect(
      service.get('/test-empty', { adapter: okAdapter('') })
    ).resolves.toBeUndefined()
  })

  it('非统一结构（没有 code 字段）直接透传响应体', async () => {
    const payload = { raw: true }
    await expect(
      service.get('/test-raw', { adapter: okAdapter(payload) })
    ).resolves.toEqual(payload)
  })

  it('业务码 200 但没有 data 时返回原始响应体', async () => {
    const payload = { code: 200, message: 'ok' }
    await expect(
      service.get('/test-no-data', { adapter: okAdapter(payload) })
    ).resolves.toEqual(payload)
  })

  it('responseType=blob 时直接返回二进制数据', async () => {
    const blob = new Blob(['file-content'])
    await expect(
      service.get('/test-blob', { responseType: 'blob', adapter: okAdapter(blob) })
    ).resolves.toBe(blob)
  })

  it('request 泛型入口返回解包后的业务类型', async () => {
    const adapter = okAdapter({ code: 200, data: 'wrapped' })
    await expect(request<string>({ url: '/test-wrapper', method: 'GET', adapter })).resolves.toBe(
      'wrapped'
    )
  })

  it('HTTP 2xx 但业务码非 200 时提示后端消息并拒绝', async () => {
    const adapter = okAdapter({ code: 500, message: '业务失败' })

    await expect(service.get('/test-biz-error', { adapter })).rejects.toThrow('业务失败')
    expect(errorMock).toHaveBeenCalledWith('业务失败')
  })

  it('业务码非 200 且没有消息时使用兜底文案', async () => {
    const adapter = okAdapter({ code: 400 })

    await expect(service.get('/test-biz-empty', { adapter })).rejects.toThrow('Error')
    expect(errorMock).toHaveBeenCalledWith('请求失败')
  })
})

describe('错误分支', () => {
  it.each([
    [400, '请求参数错误'],
    [403, '无权限访问该资源'],
    [404, '请求的资源不存在'],
    [405, '请求方法不支持'],
    [409, '当前状态不允许该操作'],
    [500, '服务器异常，请稍后重试'],
    [503, '服务暂时不可用，请稍后重试'],
    [418, '网络异常，请稍后重试']
  ])('HTTP %s 且无后端消息时使用兜底文案「%s」', async (status, expected) => {
    const adapter = errorAdapter(status as number)

    await expect(service.get(`/test-status-${status}`, { adapter })).rejects.toBeInstanceOf(Error)
    expect(errorMock).toHaveBeenCalledWith(expected)
  })

  it('优先展示后端返回的错误消息', async () => {
    const adapter = errorAdapter(404, { message: '活动不存在' })

    await expect(service.get('/test-backend-message', { adapter })).rejects.toBeInstanceOf(Error)
    expect(errorMock).toHaveBeenCalledWith('活动不存在')
  })

  it('无响应对象的网络错误使用网络异常文案', async () => {
    const adapter = vi.fn(async () => {
      throw new Error('offline')
    })

    await expect(
      service.get('/test-network-error', { adapter })
    ).rejects.toThrow('offline')
    expect(errorMock).toHaveBeenCalledWith('网络异常，请稍后重试')
  })

  it('取消的请求保持静默，不弹错误提示', async () => {
    const adapter = vi.fn(async () => {
      throw new axios.Cancel('cancelled')
    })

    await expect(
      service.get('/test-cancel', { adapter })
    ).rejects.toSatisfy((error: unknown) => axios.isCancel(error))
    expect(errorMock).not.toHaveBeenCalled()
  })

  it('401 清空登录态并保持静默，不弹错误提示', async () => {
    const adapter = errorAdapter(401, { message: '登录已过期' })

    await expect(service.get('/test-401', { adapter })).rejects.toBeInstanceOf(AxiosError)
    expect(logoutMock).toHaveBeenCalledTimes(1)
    expect(errorMock).not.toHaveBeenCalled()
    expect(warningMock).not.toHaveBeenCalled()
  })

  it('429 优先使用后端消息并附带 Retry-After 秒数', async () => {
    const adapter = errorAdapter(429, { message: '操作过于频繁' }, { 'retry-after': '30' })

    await expect(service.get('/test-429-retry', { adapter })).rejects.toBeInstanceOf(Error)
    expect(warningMock).toHaveBeenCalledWith('操作过于频繁（约 30 秒后可重试）')
    expect(errorMock).not.toHaveBeenCalled()
  })

  it('429 没有 Retry-After 时只展示后端消息', async () => {
    const adapter = errorAdapter(429, { message: '操作过于频繁' })

    await expect(service.get('/test-429', { adapter })).rejects.toBeInstanceOf(Error)
    expect(warningMock).toHaveBeenCalledWith('操作过于频繁')
  })
})

describe('写请求去重', () => {
  it('相同请求在响应返回前只放行一次，完成后释放去重键', async () => {
    let resolveFirst!: (value: string) => void
    const adapter = vi.fn(
      (config: InternalAxiosRequestConfig) =>
        new Promise<AxiosResponse>((resolve) => {
          resolveFirst = (value) => resolve(makeResponse(config, { code: 200, data: value }))
        })
    )

    const first = service.post('/test-dedupe', { value: 1 }, { adapter })
    // 等第一个请求的拦截器把去重键登记完成
    await Promise.resolve()
    const second = service.post('/test-dedupe', { value: 1 }, { adapter })
    const secondError = await second.then(
      () => null,
      (error) => error
    )

    expect(axios.isCancel(secondError)).toBe(true)
    expect(warningMock).toHaveBeenCalledWith('请求处理中，请勿重复提交')
    expect(adapter).toHaveBeenCalledTimes(1)

    resolveFirst('first-ok')
    await expect(first).resolves.toBe('first-ok')

    const retryAdapter = okAdapter({ code: 200, data: 'second-ok' })
    await expect(
      service.post('/test-dedupe', { value: 1 }, { adapter: retryAdapter })
    ).resolves.toBe('second-ok')
    expect(retryAdapter).toHaveBeenCalledTimes(1)
  })

  it('不同请求体不被误判为重复请求', async () => {
    const adapter = vi.fn(async (config: InternalAxiosRequestConfig) =>
      makeResponse(config, { code: 200, data: config.data })
    )

    const [first, second] = await Promise.all([
      service.post('/test-dedupe-body', { value: 1 }, { adapter }),
      service.post('/test-dedupe-body', { value: 2 }, { adapter })
    ])

    expect(adapter).toHaveBeenCalledTimes(2)
    // axios 会在进入适配器前把对象请求体序列化为 JSON 字符串
    expect(first).toBe('{"value":1}')
    expect(second).toBe('{"value":2}')
  })

  it('GET 查询请求不做去重', async () => {
    const adapter = okAdapter({ code: 200, data: 'ok' })

    await Promise.all([
      service.get('/test-dedupe-get', { adapter }),
      service.get('/test-dedupe-get', { adapter })
    ])

    expect(adapter).toHaveBeenCalledTimes(2)
  })

  it('FormData 上传不做去重', async () => {
    const adapter = okAdapter({ code: 200, data: 'ok' })
    const formData = new FormData()
    formData.append('file', 'content')

    await Promise.all([
      service.post('/test-dedupe-form', formData, { adapter }),
      service.post('/test-dedupe-form', formData, { adapter })
    ])

    expect(adapter).toHaveBeenCalledTimes(2)
  })

  it('请求失败后同样释放去重键，允许再次提交', async () => {
    const failingAdapter = errorAdapter(500, { message: '服务器异常' })
    const first = service.post('/test-dedupe-release', { value: 1 }, { adapter: failingAdapter })
    const failure = await first.then(
      () => null,
      (error) => error
    )
    expect(failure).toBeInstanceOf(Error)

    const successAdapter = okAdapter({ code: 200, data: 'recovered' })
    await expect(
      service.post('/test-dedupe-release', { value: 1 }, { adapter: successAdapter })
    ).resolves.toBe('recovered')
    expect(successAdapter).toHaveBeenCalledTimes(1)
  })
})
