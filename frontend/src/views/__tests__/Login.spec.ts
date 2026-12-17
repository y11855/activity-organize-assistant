// 组件测试：登录页（图形验证码、密码登录、邮箱验证码登录、失败刷新验证码）
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus, { ElMessage } from 'element-plus'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi, type MockInstance } from 'vitest'

const { pushMock, setLoginInfoMock } = vi.hoisted(() => ({
  pushMock: vi.fn(),
  setLoginInfoMock: vi.fn()
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: pushMock })
}))
vi.mock('@/stores', () => ({
  useUserStore: () => ({ setLoginInfo: setLoginInfoMock })
}))
vi.mock('@/api/auth', () => ({
  login: vi.fn(),
  loginByEmailCode: vi.fn(),
  getCaptcha: vi.fn(),
  sendEmailCode: vi.fn(),
  sendResetCode: vi.fn(),
  resetPassword: vi.fn()
}))
vi.mock('@/utils', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/utils')>()
  return {
    ...actual,
    // 防抖逻辑已在 utils 单测覆盖，这里直接执行以便断言登录流程
    debounce: (fn: (...args: any[]) => any) => fn
  }
})
vi.mock('@/utils/loginCrypto', () => ({
  encryptPassword: vi.fn()
}))

import Login from '../Login.vue'
import {
  getCaptcha,
  login,
  loginByEmailCode,
  resetPassword,
  sendEmailCode,
  sendResetCode
} from '@/api/auth'
import { encryptPassword } from '@/utils/loginCrypto'
import type { LoginVO } from '@/types'

const mockGetCaptcha = vi.mocked(getCaptcha)
const mockLogin = vi.mocked(login)
const mockLoginByEmailCode = vi.mocked(loginByEmailCode)
const mockSendEmailCode = vi.mocked(sendEmailCode)
const mockSendResetCode = vi.mocked(sendResetCode)
const mockResetPassword = vi.mocked(resetPassword)
const mockEncryptPassword = vi.mocked(encryptPassword)

const loginResult: LoginVO = {
  token: 'token-1',
  id: '1',
  username: 'alice',
  nickname: '爱丽丝',
  email: 'alice@example.com',
  roles: ['member'],
  roleNames: ['普通用户'],
  permissions: ['activity:view']
}

const mounted: VueWrapper[] = []
let warningSpy: MockInstance<typeof ElMessage.warning>
let errorSpy: MockInstance<typeof ElMessage.error>
let successSpy: MockInstance<typeof ElMessage.success>

async function mountLogin() {
  const wrapper = mount(Login, { global: { plugins: [ElementPlus] } })
  mounted.push(wrapper)
  await flushPromises()
  return wrapper
}

function passwordLoginButton(wrapper: VueWrapper) {
  return wrapper.findAll('.login__submit')[0]
}

async function fillPasswordForm(wrapper: VueWrapper) {
  await wrapper.find('input[placeholder="请输入用户名"]').setValue('alice')
  await wrapper.find('input[placeholder="请输入密码"]').setValue('secret-123')
  await wrapper.find('input[placeholder="请输入验证码"]').setValue('abcd')
}

async function switchToEmailLogin(wrapper: VueWrapper) {
  wrapper.findComponent({ name: 'ElTabs' }).vm.$emit('update:modelValue', 'email')
  await nextTick()
}

beforeEach(() => {
  pushMock.mockReset()
  setLoginInfoMock.mockReset()
  mockGetCaptcha.mockReset()
  mockGetCaptcha.mockResolvedValue({
    key: 'captcha-key',
    imageBase64: 'data:image/png;base64,xxx'
  })
  mockLogin.mockReset()
  mockLoginByEmailCode.mockReset()
  mockSendEmailCode.mockReset()
  mockSendResetCode.mockReset()
  mockResetPassword.mockReset()
  mockEncryptPassword.mockReset()
  warningSpy = vi.spyOn(ElMessage, 'warning').mockImplementation((() => ({ close: () => {} })) as any)
  errorSpy = vi.spyOn(ElMessage, 'error').mockImplementation((() => ({ close: () => {} })) as any)
  successSpy = vi.spyOn(ElMessage, 'success').mockImplementation((() => ({ close: () => {} })) as any)
})

afterEach(() => {
  mounted.splice(0).forEach((wrapper) => wrapper.unmount())
})

describe('Login', () => {
  it('挂载后加载图形验证码并展示图片', async () => {
    const wrapper = await mountLogin()

    expect(mockGetCaptcha).toHaveBeenCalledTimes(1)
    expect(wrapper.find('.login__captcha-img').attributes('src')).toBe(
      'data:image/png;base64,xxx'
    )
  })

  it('密码登录缺少必填项时提示，不发起加密与登录请求', async () => {
    const wrapper = await mountLogin()

    await passwordLoginButton(wrapper).trigger('click')
    await flushPromises()

    expect(warningSpy).toHaveBeenCalledWith('请输入用户名、密码和验证码')
    expect(mockEncryptPassword).not.toHaveBeenCalled()
    expect(mockLogin).not.toHaveBeenCalled()
  })

  it('密码登录：加密密码后提交，成功后写入登录态并跳转首页', async () => {
    mockEncryptPassword.mockResolvedValue('encrypted-password')
    mockLogin.mockResolvedValue(loginResult)
    const wrapper = await mountLogin()
    await fillPasswordForm(wrapper)

    await passwordLoginButton(wrapper).trigger('click')
    await flushPromises()

    expect(mockEncryptPassword).toHaveBeenCalledWith('secret-123')
    expect(mockLogin).toHaveBeenCalledWith({
      username: 'alice',
      password: 'encrypted-password',
      captchaKey: 'captcha-key',
      captchaCode: 'abcd'
    })
    expect(setLoginInfoMock).toHaveBeenCalledWith(loginResult)
    expect(successSpy).toHaveBeenCalledWith('欢迎，爱丽丝')
    expect(pushMock).toHaveBeenCalledWith('/dashboard')
  })

  it('密码加密失败时提示错误且不发起登录请求', async () => {
    mockEncryptPassword.mockRejectedValue(new Error('rsa failed'))
    const wrapper = await mountLogin()
    await fillPasswordForm(wrapper)

    await passwordLoginButton(wrapper).trigger('click')
    await flushPromises()

    expect(errorSpy).toHaveBeenCalledWith('密码加密失败，请刷新页面后重试')
    expect(mockLogin).not.toHaveBeenCalled()
    expect(setLoginInfoMock).not.toHaveBeenCalled()
  })

  it('密码登录失败时重新加载图形验证码', async () => {
    mockEncryptPassword.mockResolvedValue('encrypted-password')
    mockLogin.mockRejectedValue(new Error('captcha expired'))
    const wrapper = await mountLogin()
    await fillPasswordForm(wrapper)

    await passwordLoginButton(wrapper).trigger('click')
    await flushPromises()

    expect(mockLogin).toHaveBeenCalledTimes(1)
    expect(mockGetCaptcha).toHaveBeenCalledTimes(2)
    expect(setLoginInfoMock).not.toHaveBeenCalled()
  })

  it('邮箱验证码登录：提交邮箱与验证码，成功后写入登录态并跳转首页', async () => {
    mockLoginByEmailCode.mockResolvedValue(loginResult)
    const wrapper = await mountLogin()
    await switchToEmailLogin(wrapper)

    await wrapper.find('input[placeholder="请输入已绑定的邮箱"]').setValue('alice@example.com')
    await wrapper.find('input[placeholder="请输入6位验证码"]').setValue('123456')
    await wrapper.findAll('.login__submit')[1].trigger('click')
    await flushPromises()

    expect(mockLoginByEmailCode).toHaveBeenCalledWith({
      email: 'alice@example.com',
      code: '123456'
    })
    expect(setLoginInfoMock).toHaveBeenCalledWith(loginResult)
    expect(successSpy).toHaveBeenCalledWith('欢迎，爱丽丝')
    expect(pushMock).toHaveBeenCalledWith('/dashboard')
  })

  it('邮箱验证码登录缺少必填项时提示', async () => {
    const wrapper = await mountLogin()
    await switchToEmailLogin(wrapper)

    await wrapper.findAll('.login__submit')[1].trigger('click')
    await flushPromises()

    expect(warningSpy).toHaveBeenCalledWith('请输入邮箱和验证码')
    expect(mockLoginByEmailCode).not.toHaveBeenCalled()
  })

  it('发送邮箱验证码前校验邮箱格式', async () => {
    const wrapper = await mountLogin()
    await switchToEmailLogin(wrapper)
    await wrapper.find('input[placeholder="请输入已绑定的邮箱"]').setValue('not-an-email')

    const sendButton = wrapper.findAll('button').find((button) => button.text().includes('获取验证码'))!
    await sendButton.trigger('click')
    await flushPromises()

    expect(warningSpy).toHaveBeenCalledWith('请输入正确的邮箱')
    expect(mockSendEmailCode).not.toHaveBeenCalled()
  })
})
