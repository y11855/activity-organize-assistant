// 单元测试：登录密码 RSA 加密（公钥每次实时获取、加密失败不允许降级明文）
import { beforeEach, describe, expect, it, vi } from 'vitest'

const { setPublicKeyMock, encryptMock } = vi.hoisted(() => ({
  setPublicKeyMock: vi.fn(),
  encryptMock: vi.fn()
}))

vi.mock('jsencrypt', () => ({
  default: class {
    setPublicKey(key: string) {
      setPublicKeyMock(key)
    }

    encrypt(value: string) {
      return encryptMock(value)
    }
  }
}))

vi.mock('@/api/request', () => ({
  request: vi.fn()
}))

import { request } from '@/api/request'
import { encryptPassword } from '../loginCrypto'

const mockRequest = vi.mocked(request)

describe('encryptPassword', () => {
  beforeEach(() => {
    mockRequest.mockReset()
    setPublicKeyMock.mockReset()
    encryptMock.mockReset()
  })

  it('获取后端公钥并加密密码', async () => {
    mockRequest.mockResolvedValue({ publicKey: '-----BEGIN PUBLIC KEY-----mock' })
    encryptMock.mockReturnValue('encrypted-password')

    await expect(encryptPassword('secret-123')).resolves.toBe('encrypted-password')

    expect(mockRequest).toHaveBeenCalledWith({
      url: '/auth/public-key',
      method: 'GET'
    })
    expect(setPublicKeyMock).toHaveBeenCalledWith('-----BEGIN PUBLIC KEY-----mock')
    expect(encryptMock).toHaveBeenCalledWith('secret-123')
  })

  it('每次加密都重新获取公钥，避免后端重启后仍使用旧公钥', async () => {
    mockRequest
      .mockResolvedValueOnce({ publicKey: 'first-key' })
      .mockResolvedValueOnce({ publicKey: 'second-key' })
    encryptMock.mockReturnValue('cipher')

    await encryptPassword('p1')
    await encryptPassword('p2')

    expect(mockRequest).toHaveBeenCalledTimes(2)
    expect(setPublicKeyMock).toHaveBeenNthCalledWith(1, 'first-key')
    expect(setPublicKeyMock).toHaveBeenNthCalledWith(2, 'second-key')
  })

  it('加密失败时抛错，绝不返回空串或降级为明文', async () => {
    mockRequest.mockResolvedValue({ publicKey: 'key' })
    encryptMock.mockReturnValue(false)

    await expect(encryptPassword('secret-123')).rejects.toThrow('密码加密失败')
  })

  it('获取公钥失败时直接向上抛出，不继续加密', async () => {
    mockRequest.mockRejectedValue(new Error('network'))

    await expect(encryptPassword('secret-123')).rejects.toThrow('network')
    expect(encryptMock).not.toHaveBeenCalled()
  })
})
