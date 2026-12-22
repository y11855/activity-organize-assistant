// 单元测试：分片上传（初始化/续传/重试/暂停）与可暂停下载器（Range 续传/异常处理）
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  CHUNK_THRESHOLD,
  ResumableDownload,
  UploadPausedError,
  sha256Hex,
  uploadChunked,
  type ChunkProgress,
  type ChunkUploadOptions
} from '../fileTransfer'
import { getChunkStatus, initChunkUpload, mergeChunks, uploadChunk } from '@/api/file'
import { downloadBlob } from '@/utils'
import { useUserStore } from '@/stores'
import type { ActivityFileVO, ChunkInitVO, ChunkStatusVO } from '@/types'

vi.mock('@/api/file', () => ({
  getChunkStatus: vi.fn(),
  initChunkUpload: vi.fn(),
  mergeChunks: vi.fn(),
  uploadChunk: vi.fn()
}))
vi.mock('@/stores', () => ({
  useUserStore: vi.fn()
}))
vi.mock('@/utils', () => ({
  downloadBlob: vi.fn()
}))

const mockInit = vi.mocked(initChunkUpload)
const mockStatus = vi.mocked(getChunkStatus)
const mockUpload = vi.mocked(uploadChunk)
const mockMerge = vi.mocked(mergeChunks)
const mockDownloadBlob = vi.mocked(downloadBlob)
const mockUseUserStore = vi.mocked(useUserStore)
const fetchMock = vi.fn()
const digestMock = vi.fn()

const mergedFile = {
  id: 'file-1',
  activityId: '100',
  name: 'demo.bin',
  size: 5,
  url: '/api/files/file-1/download',
  createTime: '2026-12-17 10:00:00'
} as ActivityFileVO

/** 兼容真实 Blob 与测试用的分片替身，统一读取成字节数组 */
async function bytesOf(blob: Blob): Promise<number[]> {
  const candidate = blob as unknown as { arrayBuffer?: () => Promise<ArrayBuffer> }
  if (typeof candidate.arrayBuffer === 'function') {
    return Array.from(new Uint8Array(await candidate.arrayBuffer()))
  }
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(Array.from(new Uint8Array(reader.result as ArrayBuffer)))
    reader.onerror = () => reject(reader.error)
    reader.readAsArrayBuffer(blob)
  })
}

/** 构造带切片能力的文件替身：避免依赖 jsdom 的 Blob.arrayBuffer 实现 */
function makeFile(bytes: number[], name = 'demo.bin'): File {
  const data = Uint8Array.from(bytes)
  return {
    size: data.length,
    name,
    // 秒传需要整文件指纹，这里同样提供 arrayBuffer 读取能力
    arrayBuffer: () => Promise.resolve(data.buffer.slice(data.byteOffset, data.byteOffset + data.byteLength)),
    slice(start: number, end: number) {
      const part = data.slice(start, end)
      return {
        size: part.length,
        arrayBuffer: () => Promise.resolve(part.buffer.slice(part.byteOffset, part.byteOffset + part.byteLength))
      } as unknown as Blob
    }
  } as unknown as File
}

function makeInit(overrides: Partial<ChunkInitVO> = {}): ChunkInitVO {
  return {
    uploadId: 'upload-1',
    chunkSize: 3,
    totalChunks: 2,
    ...overrides
  }
}

function makeStatus(overrides: Partial<ChunkStatusVO> = {}): ChunkStatusVO {
  return {
    uploadId: 'upload-1',
    fileName: 'demo.bin',
    fileSize: 5,
    chunkSize: 3,
    totalChunks: 2,
    uploadedChunks: [],
    merged: false,
    ...overrides
  }
}

function makeOptions(overrides: Partial<ChunkUploadOptions> = {}): ChunkUploadOptions {
  return {
    activityId: '100',
    signal: new AbortController().signal,
    ...overrides
  }
}

interface FakeResponseOptions {
  status?: number
  headers?: Record<string, string>
  chunks?: Uint8Array[]
  body?: null
  readError?: Error
}

function fakeResponse(options: FakeResponseOptions = {}): Response {
  const status = options.status ?? 200
  const headers = options.headers ?? {}
  let index = 0
  const reader = {
    read: vi.fn(async () => {
      if (options.readError) {
        throw options.readError
      }
      const chunk = options.chunks?.[index++]
      return chunk ? { done: false, value: chunk } : { done: true, value: undefined }
    })
  }
  return {
    ok: status >= 200 && status < 300,
    status,
    headers: { get: (name: string) => headers[name] ?? null },
    body: options.body === null ? null : { getReader: () => reader }
  } as unknown as Response
}

beforeEach(() => {
  mockInit.mockReset()
  mockStatus.mockReset()
  mockUpload.mockReset()
  mockMerge.mockReset()
  mockDownloadBlob.mockReset()
  mockUseUserStore.mockReset()
  fetchMock.mockReset()
  digestMock.mockReset()

  digestMock.mockResolvedValue(Uint8Array.from([0xab, 0xcd]).buffer)
  vi.stubGlobal('crypto', { subtle: { digest: digestMock } })
  vi.stubGlobal('fetch', fetchMock)
  mockUseUserStore.mockReturnValue({ token: 'token-1' } as unknown as ReturnType<typeof useUserStore>)

  mockInit.mockResolvedValue(makeInit())
  mockStatus.mockResolvedValue(makeStatus())
  mockUpload.mockResolvedValue(undefined)
  mockMerge.mockResolvedValue(mergedFile)
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('uploadChunked 秒传', () => {
  it('命中秒传时不上传任何分片，直接回调并返回 null', async () => {
    const file = makeFile([1, 2, 3, 4, 5])
    const onInstant = vi.fn()
    mockInit.mockResolvedValue(
      makeInit({ uploadId: '', chunkSize: 0, totalChunks: 0, instant: true, fileId: 'file-1' })
    )

    const result = await uploadChunked(file, makeOptions({ onInstant }))

    expect(result).toBeNull()
    expect(onInstant).toHaveBeenCalledWith(expect.objectContaining({ instant: true, fileId: 'file-1' }))
    expect(mockStatus).not.toHaveBeenCalled()
    expect(mockUpload).not.toHaveBeenCalled()
    expect(mockMerge).not.toHaveBeenCalled()
  })
})

describe('sha256Hex', () => {
  it('计算分片摘要并输出小写十六进制', async () => {
    const data = Uint8Array.from([1, 2, 3])

    await expect(sha256Hex(data)).resolves.toBe('abcd')
    expect(digestMock).toHaveBeenCalledWith('SHA-256', data)
  })
})

describe('uploadChunked', () => {
  it('新上传：初始化会话、逐片上传带摘要的分片、合并并上报进度', async () => {
    const file = makeFile([1, 2, 3, 4, 5])
    const init = makeInit()
    const status = makeStatus()
    // 后端 Long 以字符串下发，客户端需转成数字再参与分片计算
    init.chunkSize = '3' as unknown as number
    mockInit.mockResolvedValue(init)
    mockStatus.mockResolvedValue(status)
    // 模拟上传进度回调，覆盖分片内进度上报分支
    mockUpload.mockImplementation(async (_id, _index, _chunk, _hash, onProgress) => {
      onProgress?.(50)
    })

    const progress: ChunkProgress[] = []
    const onInit = vi.fn()
    const onPhase = vi.fn()
    const onRetry = vi.fn()
    const signal = new AbortController().signal

    const result = await uploadChunked(
      file,
      makeOptions({
        name: '自定义.bin',
        description: '说明',
        signal,
        onInit,
        onProgress: (value) => progress.push(value),
        onPhase,
        onRetry
      })
    )

    expect(result).toEqual(mergedFile)
    expect(mockInit).toHaveBeenCalledWith({
      activityId: '100',
      fileName: '自定义.bin',
      fileSize: 5,
      description: '说明',
      // 整文件指纹由 SHA-256 计算，测试里 digest 被打桩成 abcd
      fileSha256: 'abcd'
    })
    expect(mockStatus).toHaveBeenCalledWith('upload-1')
    expect(onInit).toHaveBeenCalledWith({ uploadId: 'upload-1', chunkSize: 3, totalChunks: 2 })
    expect(mockUpload).toHaveBeenCalledTimes(2)
    expect(mockUpload.mock.calls.map((call) => call[1])).toEqual([0, 1])
    expect(mockUpload).toHaveBeenNthCalledWith(
      1,
      'upload-1',
      0,
      expect.anything(),
      'abcd',
      expect.any(Function),
      signal
    )
    expect(mockUpload.mock.calls[0][2].size).toBe(3)
    expect(mockUpload.mock.calls[1][2].size).toBe(2)
    expect(onRetry).not.toHaveBeenCalled()
    expect(progress[0]).toEqual({ percent: 0, uploadedChunks: 0, totalChunks: 2 })
    expect(progress.at(-1)).toEqual({ percent: 100, uploadedChunks: 2, totalChunks: 2 })
    // 第一片大小为 3，上传一半时整体进度约 30%
    expect(progress.some((item) => item.percent === 30)).toBe(true)
    expect(onPhase.mock.calls).toEqual([['uploading'], ['merging']])
    expect(mockMerge).toHaveBeenCalledWith('upload-1')
  })

  it('断点续传：跳过已上传分片，并从已上传字节数开始计算进度', async () => {
    const file = makeFile([1, 2, 3, 4, 5])
    const status = makeStatus({ uploadedChunks: [0] })
    status.chunkSize = '3' as unknown as number
    mockStatus.mockResolvedValue(status)

    const progress: ChunkProgress[] = []
    const onInit = vi.fn()
    const onRetry = vi.fn()

    const result = await uploadChunked(
      file,
      makeOptions({
        uploadId: 'upload-1',
        onInit,
        onProgress: (value) => progress.push(value),
        onRetry
      })
    )

    expect(result).toEqual(mergedFile)
    expect(mockInit).not.toHaveBeenCalled()
    expect(mockStatus).toHaveBeenCalledWith('upload-1')
    expect(onInit).toHaveBeenCalledWith({ uploadId: 'upload-1', chunkSize: 3, totalChunks: 2 })
    expect(mockUpload).toHaveBeenCalledTimes(1)
    expect(mockUpload.mock.calls[0][1]).toBe(1)
    expect(progress[0]).toEqual({ percent: 60, uploadedChunks: 1, totalChunks: 2 })
    expect(progress.at(-1)).toEqual({ percent: 100, uploadedChunks: 2, totalChunks: 2 })
    expect(onRetry).not.toHaveBeenCalled()
  })

  it('服务端已合并时直接返回记录，不重复上传分片', async () => {
    const file = makeFile([1, 2, 3, 4, 5])
    mockStatus.mockResolvedValue(makeStatus({ merged: true, uploadedChunks: [0, 1] }))
    const onPhase = vi.fn()

    const result = await uploadChunked(file, makeOptions({ uploadId: 'upload-1', onPhase }))

    expect(result).toEqual(mergedFile)
    expect(mockUpload).not.toHaveBeenCalled()
    expect(mockMerge).toHaveBeenCalledWith('upload-1')
    expect(onPhase).not.toHaveBeenCalled()
  })

  it('分片上传失败后自动重试，成功后通知重传结果', async () => {
    vi.useFakeTimers()
    const file = makeFile([1, 2, 3])
    mockInit.mockResolvedValue(makeInit({ totalChunks: 1 }))
    mockStatus.mockResolvedValue(makeStatus({ fileSize: 3, totalChunks: 1 }))
    mockUpload.mockRejectedValueOnce(new Error('network')).mockResolvedValue(undefined)
    const onRetry = vi.fn()

    const promise = uploadChunked(file, makeOptions({ onRetry }))
    await vi.advanceTimersByTimeAsync(300)

    await expect(promise).resolves.toEqual(mergedFile)
    expect(mockUpload).toHaveBeenCalledTimes(2)
    expect(onRetry.mock.calls).toEqual([
      [0, false],
      [0, true]
    ])
  })

  it('同一分片连续失败三次后抛出错误', async () => {
    vi.useFakeTimers()
    const file = makeFile([1, 2, 3])
    mockInit.mockResolvedValue(makeInit({ totalChunks: 1 }))
    mockStatus.mockResolvedValue(makeStatus({ fileSize: 3, totalChunks: 1 }))
    mockUpload.mockRejectedValue(new Error('server error'))
    const onRetry = vi.fn()

    const promise = uploadChunked(file, makeOptions({ onRetry }))
    const assertion = expect(promise).rejects.toThrow('server error')
    await vi.advanceTimersByTimeAsync(1000)
    await assertion

    expect(mockUpload).toHaveBeenCalledTimes(3)
    expect(onRetry.mock.calls).toEqual([
      [0, false],
      [0, false]
    ])
  })

  it('上传前已触发暂停信号时抛出 UploadPausedError，不发送分片', async () => {
    const file = makeFile([1, 2, 3, 4, 5])
    const controller = new AbortController()
    controller.abort()
    const onPhase = vi.fn()

    await expect(
      uploadChunked(file, makeOptions({ signal: controller.signal, onPhase }))
    ).rejects.toBeInstanceOf(UploadPausedError)

    expect(mockUpload).not.toHaveBeenCalled()
    expect(mockMerge).not.toHaveBeenCalled()
    expect(onPhase).toHaveBeenCalledWith('uploading')
  })

  it('上传过程中暂停时不再重试，直接抛出 UploadPausedError', async () => {
    const file = makeFile([1, 2, 3])
    mockInit.mockResolvedValue(makeInit({ totalChunks: 1 }))
    mockStatus.mockResolvedValue(makeStatus({ fileSize: 3, totalChunks: 1 }))
    const controller = new AbortController()
    mockUpload.mockImplementation(async () => {
      controller.abort()
      throw new Error('network')
    })
    const onRetry = vi.fn()

    await expect(
      uploadChunked(file, makeOptions({ signal: controller.signal, onRetry }))
    ).rejects.toBeInstanceOf(UploadPausedError)

    expect(mockUpload).toHaveBeenCalledTimes(1)
    expect(onRetry).not.toHaveBeenCalled()
  })

  it('演示损坏分片：首次上传坏数据，重传使用原始分片但摘要不变', async () => {
    vi.useFakeTimers()
    const file = makeFile([1, 2, 3])
    mockInit.mockResolvedValue(makeInit({ totalChunks: 1 }))
    mockStatus.mockResolvedValue(makeStatus({ fileSize: 3, totalChunks: 1 }))
    mockUpload.mockRejectedValueOnce(new Error('hash mismatch')).mockResolvedValue(undefined)
    const onRetry = vi.fn()

    const promise = uploadChunked(file, makeOptions({ corruptIndex: 0, onRetry }))
    await vi.advanceTimersByTimeAsync(300)
    await promise

    expect(mockUpload).toHaveBeenCalledTimes(2)
    const firstPayload = mockUpload.mock.calls[0][2]
    const secondPayload = mockUpload.mock.calls[1][2]
    expect(firstPayload).not.toBe(secondPayload)
    expect(await bytesOf(firstPayload)).toEqual([1 ^ 0xff, 2, 3])
    expect(await bytesOf(secondPayload)).toEqual([1, 2, 3])
    expect(mockUpload.mock.calls[0][3]).toBe('abcd')
    expect(mockUpload.mock.calls[1][3]).toBe('abcd')
    expect(onRetry.mock.calls).toEqual([
      [0, false],
      [0, true]
    ])
  })
})

describe('ResumableDownload', () => {
  it('携带 token 下载完整文件并回调进度', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        headers: { 'Content-Length': '6' },
        chunks: [Uint8Array.from([1, 2, 3]), Uint8Array.from([4, 5, 6])]
      })
    )
    const onProgress = vi.fn()
    const download = new ResumableDownload('/api/files/file-1/download', 'demo.bin', onProgress)

    await expect(download.start()).resolves.toBe(true)

    expect(fetchMock).toHaveBeenCalledWith('/api/files/file-1/download', {
      headers: { Authorization: 'Bearer token-1' },
      signal: expect.any(AbortSignal)
    })
    expect(onProgress).toHaveBeenLastCalledWith(6, 6)
    expect(mockDownloadBlob).toHaveBeenCalledTimes(1)
    expect(mockDownloadBlob.mock.calls[0][1]).toBe('demo.bin')
    expect(await bytesOf(mockDownloadBlob.mock.calls[0][0] as Blob)).toEqual([1, 2, 3, 4, 5, 6])
  })

  it('未登录时不附加 Authorization 请求头', async () => {
    mockUseUserStore.mockReturnValue({ token: '' } as unknown as ReturnType<typeof useUserStore>)
    fetchMock.mockResolvedValue(
      fakeResponse({ status: 200, headers: { 'Content-Length': '1' }, chunks: [Uint8Array.from([9])] })
    )

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).resolves.toBe(true)

    expect(fetchMock).toHaveBeenCalledWith('/api/files/file-1/download', {
      headers: {},
      signal: expect.any(AbortSignal)
    })
  })

  it('服务端提前结束响应时通过 Range 从断点续传', async () => {
    fetchMock
      .mockResolvedValueOnce(
        fakeResponse({
          status: 206,
          headers: { 'Content-Range': 'bytes 0-2/6', 'Content-Length': '3' },
          chunks: [Uint8Array.from([1, 2, 3])]
        })
      )
      .mockResolvedValueOnce(
        fakeResponse({
          status: 206,
          headers: { 'Content-Range': 'bytes 3-5/6', 'Content-Length': '3' },
          chunks: [Uint8Array.from([4, 5, 6])]
        })
      )

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).resolves.toBe(true)

    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(fetchMock.mock.calls[0][1]).toMatchObject({
      headers: { Authorization: 'Bearer token-1' }
    })
    expect(fetchMock.mock.calls[1][1]).toMatchObject({
      headers: { Authorization: 'Bearer token-1', Range: 'bytes=3-' }
    })
    expect(await bytesOf(mockDownloadBlob.mock.calls[0][0] as Blob)).toEqual([1, 2, 3, 4, 5, 6])
  })

  it('服务端不支持 Range 返回 200 全量数据时清空已下载内容，避免重复拼接', async () => {
    fetchMock
      .mockResolvedValueOnce(
        fakeResponse({
          status: 206,
          headers: { 'Content-Range': 'bytes 0-2/6', 'Content-Length': '3' },
          chunks: [Uint8Array.from([1, 2, 3])]
        })
      )
      .mockResolvedValueOnce(
        fakeResponse({
          status: 200,
          headers: { 'Content-Length': '6' },
          chunks: [Uint8Array.from([1, 2, 3, 4, 5, 6])]
        })
      )

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).resolves.toBe(true)

    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(await bytesOf(mockDownloadBlob.mock.calls[0][0] as Blob)).toEqual([1, 2, 3, 4, 5, 6])
  })

  it('服务端未返回文件总长度时，读完响应流即视为完成', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        chunks: [Uint8Array.from([7, 8])]
      })
    )

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).resolves.toBe(true)

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(mockDownloadBlob).toHaveBeenCalledTimes(1)
  })

  it('网络异常且不是暂停导致时抛出提示错误', async () => {
    fetchMock.mockRejectedValue(new Error('offline'))

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).rejects.toThrow('下载失败，请检查网络')
    expect(mockDownloadBlob).not.toHaveBeenCalled()
  })

  it('下载请求返回非 2xx 状态码时抛出 HTTP 错误', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ status: 500 }))

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).rejects.toThrow('下载失败（HTTP 500）')
  })

  it('响应流读取失败时抛出下载中断错误', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 200,
        headers: { 'Content-Length': '3' },
        readError: new Error('stream broken')
      })
    )

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).rejects.toThrow('下载中断，请重试')
  })

  it('浏览器不支持流式读取时抛出提示错误', async () => {
    fetchMock.mockResolvedValue(fakeResponse({ body: null }))

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).rejects.toThrow('浏览器不支持流式下载')
  })

  it('请求阶段暂停时返回 false，不触发本地下载', async () => {
    let rejectFetch!: (error: Error) => void
    fetchMock.mockImplementation(
      () =>
        new Promise((_resolve, reject) => {
          rejectFetch = reject
        })
    )
    const download = new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn())

    const promise = download.start()
    download.pause()
    rejectFetch(new Error('aborted'))

    await expect(promise).resolves.toBe(false)
    expect(mockDownloadBlob).not.toHaveBeenCalled()
  })

  it('读取响应流阶段暂停时返回 false，且不保存半截文件', async () => {
    let rejectRead!: (error: Error) => void
    const response = {
      ok: true,
      status: 200,
      headers: { get: (name: string) => (name === 'Content-Length' ? '3' : null) },
      body: {
        getReader: () => ({
          read: () => new Promise((_resolve, reject) => (rejectRead = reject))
        })
      }
    } as unknown as Response
    fetchMock.mockResolvedValue(response)
    const download = new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn())

    const promise = download.start()
    // 等待 fetch 结果与首个进度回调执行完，确保已进入 reader.read()
    await Promise.resolve()
    await Promise.resolve()
    download.pause()
    rejectRead(new Error('aborted'))

    await expect(promise).resolves.toBe(false)
    expect(mockDownloadBlob).not.toHaveBeenCalled()
  })

  it('服务端提前结束且没有新增数据时停止续传，不陷入死循环', async () => {
    fetchMock.mockResolvedValue(
      fakeResponse({
        status: 206,
        headers: { 'Content-Range': 'bytes 0-2/6', 'Content-Length': '3' },
        chunks: []
      })
    )

    await expect(
      new ResumableDownload('/api/files/file-1/download', 'demo.bin', vi.fn()).start()
    ).resolves.toBe(true)

    expect(fetchMock).toHaveBeenCalledTimes(1)
    expect(mockDownloadBlob).toHaveBeenCalledTimes(1)
  })
})

describe('常量', () => {
  it('分片阈值保持 5MB', () => {
    expect(CHUNK_THRESHOLD).toBe(5 * 1024 * 1024)
  })
})
